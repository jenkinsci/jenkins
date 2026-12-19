/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package hudson.node_monitors;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.Util;
import hudson.model.AdministrativeMonitor;
import hudson.model.Computer;
import hudson.model.ComputerSet;
import hudson.model.Descriptor;
import hudson.slaves.OfflineCause;
import hudson.util.FormValidation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.util.SystemProperties;
import jenkins.util.Timer;
import net.jcip.annotations.GuardedBy;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.QueryParameter;

/**
 * Convenient base class for common {@link NodeMonitor} implementation
 * where the "monitoring" consists of executing something periodically on every node
 * and taking some action based on its result.
 *
 * @param <T>
 *     represents the result of the monitoring.
 * @author Kohsuke Kawaguchi
 */
public abstract class AbstractNodeMonitorDescriptor<T> extends Descriptor<NodeMonitor> {
    private static long PERIOD = TimeUnit.MINUTES.toMillis(SystemProperties.getInteger(AbstractNodeMonitorDescriptor.class.getName() + ".periodMinutes", 60));

    /**
     * How often a failed observation of a monitor that is not {@linkplain #isPeriodic() periodic} is retried
     * before giving up until the next time an agent connects.
     */
    static final int MAX_RETRIES = 3;

    /**
     * Delay before the first retry of a failed observation. Doubled for every further retry.
     */
    @Restricted(NoExternalUse.class)
    static long RETRY_BASE_DELAY = TimeUnit.MINUTES.toMillis(1);

    /**
     * Default interval between two monitoring runs, used unless the user configured
     * {@link NodeMonitor#getIntervalMinutes()}.
     */
    private transient long defaultInterval = PERIOD;

    /**
     * @deprecated as of 1.522
     *      Extend from {@link AbstractAsyncNodeMonitorDescriptor}
     */
    @Deprecated
    protected AbstractNodeMonitorDescriptor() {
        this(PERIOD);
    }

    /**
     * Indicates if this monitor is capable to take agents offline in case it detects a problem.
     * If true, this will enable the configuration option to ignore the monitor.
     * Defaults to {@code true} so plugins that do not override this method behave as before.
     * Plugins that do implement a monitor that will not take agents offline should override this
     * method and return false.
     *
     * @return true if this monitor might take agents offline
     * @since 2.437
     */
    public boolean canTakeOffline() {
        return true;
    }

    /**
     * Indicates if this monitor should be run periodically.
     * <p>
     * Monitors that observe values which can change while an agent stays connected (disk space, clock difference,
     * response time, ...) should be run periodically. Monitors that observe values which are fixed for the lifetime
     * of the agent process (architecture, Java version, remoting version, ...) do not need periodic runs, they are
     * only run when an agent connects. Such monitors should override this method and return {@code false}.
     * <p>
     * Defaults to {@code true} so plugins that do not override this method behave as before.
     * If this returns {@code false} the interval cannot be configured and {@link NodeMonitor#getIntervalMillis()}
     * returns a negative value.
     * <p>
     * Since there is no periodic run to recover from a timeout or failure, observations that fail
     * (the value is {@code null} for a computer that is connected) are retried a limited number of times
     * with an increasing delay. Only the failed computers are checked again, successful results are kept.
     *
     * @return true if this monitor should be run periodically, false if it should only be run when an agent connects
     * @since TODO
     */
    public boolean isPeriodic() {
        return true;
    }

    /**
     * The interval in milliseconds between two runs of this monitor if the user did not configure one.
     * Only relevant if {@link #isPeriodic()} is {@code true}.
     *
     * @since TODO
     */
    public long getDefaultInterval() {
        return defaultInterval;
    }

    /**
     * The default interval in minutes, rounded up to a full minute.
     *
     * @see #getDefaultInterval()
     * @since TODO
     */
    public int getDefaultIntervalMinutes() {
        return (int) Math.max(1, TimeUnit.MILLISECONDS.toMinutes(getDefaultInterval() + TimeUnit.MINUTES.toMillis(1) - 1));
    }

    @Restricted(NoExternalUse.class)
    public FormValidation doCheckIntervalMinutes(@QueryParameter String value) {
        if (!Jenkins.get().hasPermission(Jenkins.MANAGE)) {
            return FormValidation.ok();
        }
        if (Util.fixEmptyAndTrim(value) == null) {
            return FormValidation.ok();
        }
        try {
            if (Integer.parseInt(value.trim()) < NodeMonitor.MIN_INTERVAL_MINUTES) {
                return FormValidation.error(Messages.AbstractNodeMonitorDescriptor_IntervalTooSmall(NodeMonitor.MIN_INTERVAL_MINUTES));
            }
        } catch (NumberFormatException e) {
            return FormValidation.error(Messages.AbstractNodeMonitorDescriptor_IntervalNotANumber());
        }
        return FormValidation.ok();
    }

    @Override
    public String getConfigPage() {
        return getViewPage(clazz, "configure.jelly");
    }

    /**
     * @deprecated as of 1.522
     *      Extend from {@link AbstractAsyncNodeMonitorDescriptor}
     */
    @Deprecated
    protected AbstractNodeMonitorDescriptor(long interval) {
        this.defaultInterval = interval;
    }

    /**
     * @deprecated as of 1.522
     *      Extend from {@link AbstractAsyncNodeMonitorDescriptor}
     */
    @Deprecated
    protected AbstractNodeMonitorDescriptor(Class<? extends NodeMonitor> clazz) {
        this(clazz, PERIOD);
    }

    /**
     * @deprecated as of 1.522
     *      Extend from {@link AbstractAsyncNodeMonitorDescriptor}
     */
    @Deprecated
    protected AbstractNodeMonitorDescriptor(Class<? extends NodeMonitor> clazz, long interval) {
        super(clazz);

        this.defaultInterval = interval;
    }

    /**
     * Represents the last record of the update.
     *
     * Once set to non-null, never be null.
     */
    private transient volatile Record record = null;

    /**
     * Represents the update activity in progress.
     */
    @GuardedBy("this")
    private transient Record inProgress = null;

    /**
     * Represents when an update activity was last started.
     */
    @GuardedBy("this")
    private transient long inProgressStarted = Long.MIN_VALUE;

    /**
     * Performs monitoring of the given computer object.
     * This method is invoked periodically to perform the monitoring of the computer.
     *
     * @return
     *      Application-specific value that represents the observed monitoring value
     *      on the given node. This value will be returned from the {@link #get(Computer)} method.
     *      If null is returned, it will be interpreted as "no observed value." This is
     *      convenient way of abandoning the observation on a particular computer,
     *      whereas {@link IOException} is useful for indicating a hard error that needs to be
     *      corrected.
     */
    protected abstract T monitor(Computer c) throws IOException, InterruptedException;

    /**
     * Performs monitoring across the board.
     *
     * @return
     *      For all the computers, report the monitored values.
     */
    protected Map<Computer, T> monitor() throws InterruptedException {
        return monitor(Arrays.asList(Jenkins.get().getComputers()));
    }

    /**
     * Performs monitoring of only the given computers. Used to retry failed observations without
     * checking the computers again that were observed successfully.
     *
     * @param computers the computers to monitor
     * @return for each of the given computers, report the monitored values.
     * @since TODO
     */
    protected Map<Computer, T> monitor(Collection<Computer> computers) throws InterruptedException {
        Map<Computer, T> data = new HashMap<>();
        for (Computer c : computers) {
            try {
                Thread.currentThread().setName("Monitoring " + c.getDisplayName() + " for " + getDisplayName());

                if (c.getChannel() == null)
                    data.put(c, null);
                else
                    data.put(c, monitor(c));
            } catch (RuntimeException | IOException e) {
                LOGGER.log(Level.WARNING, "Failed to monitor " + c.getDisplayName() + " for " + getDisplayName(), e);
            } catch (InterruptedException e) {
                throw (InterruptedException) new InterruptedException("Node monitoring " + c.getDisplayName() + " for " + getDisplayName() + " aborted.").initCause(e);
            }
        }
        return data;
    }

    /**
     * Obtains the monitoring result currently available, or null if no data is available.
     *
     * <p>
     * If no data is available, a background task to collect data will be started.
     */
    public T get(Computer c) {
        if (record == null || !record.data.containsKey(c)) {
            // if we don't have the data, schedule the check now
            triggerUpdate();
            return null;
        }
        return record.data.get(c);
    }

    /**
     * Is the monitoring activity currently in progress?
     */
    private synchronized boolean isInProgress() {
        return inProgress != null && inProgress.isAlive();
    }

    /**
     * The timestamp that indicates when the last round of the monitoring has completed.
     */
    public long getTimestamp() {
        return record == null ? 0L : record.timestamp;
    }

    public String getTimestampString() {
        if (record == null)
            return Messages.AbstractNodeMonitorDescriptor_NoDataYet();
        return Util.getTimeSpanString(System.currentTimeMillis() - record.timestamp);
    }

    /**
     * Is this monitor currently ignored?
     */
    public boolean isIgnored() {
        NodeMonitor m = ComputerSet.getMonitors().get(this);
        return m == null || m.isIgnored();
    }

    /**
     * Utility method to mark the computer online for derived classes.
     *
     * @return true
     *      if the node was actually taken online by this act (as opposed to us deciding not to do it,
     *      or the computer was already online.)
     */
    protected boolean markOnline(Computer c) {
        if (isIgnored() || c.isOnline()) return false; // noop
        c.setTemporaryOfflineCause(null);
        return true;
    }

    /**
     * Utility method to mark the computer offline for derived classes.
     *
     * @return true
     *      if the node was actually taken offline by this act (as opposed to us deciding not to do it,
     *      or the computer already marked offline.)
     */
    protected boolean markOffline(Computer c, OfflineCause oc) {
        if (isIgnored() || c.isTemporarilyOffline()) return false; // noop

        c.setTemporaryOfflineCause(oc);

        // notify the admin
        MonitorMarkedNodeOffline no = AdministrativeMonitor.all().get(MonitorMarkedNodeOffline.class);
        if (no != null)
            no.active = true;
        return true;
    }

    /**
     * @deprecated as of 1.320
     *      Use {@link #markOffline(Computer, OfflineCause)} to specify the cause.
     */
    @Deprecated
    protected boolean markOffline(Computer c) {
        return markOffline(c, null);
    }

    /**
     * @see NodeMonitor#triggerUpdate()
     */
    /*package*/ Thread triggerUpdate() {
        return triggerUpdate(null);
    }

    /**
     * @param only the computers to monitor, or null for all of them. The result for the other
     *             computers is taken from the last record.
     */
    private synchronized Thread triggerUpdate(@CheckForNull Collection<Computer> only) {
        if (inProgress != null) {
            if (!inProgress.isAlive()) {
                LOGGER.log(Level.WARNING, "Previous {0} monitoring activity died without cleaning up after itself",
                    getDisplayName());
                inProgress = null;
            } else if (System.currentTimeMillis() > inProgressStarted + getMonitoringTimeOut() + 1000) {
                // maybe it got stuck?
                LOGGER.log(Level.WARNING, "Previous {0} monitoring activity still in progress. Interrupting",
                        getDisplayName());
                inProgress.interrupt();
                inProgress = null; // we interrupted the old one so it's now dead to us.
            } else {
                // return the in progress
                return inProgress;
            }
        }
        final Record t = new Record(only);
        t.start();
        // only store the new thread if we started it
        inProgress = t;
        inProgressStarted = System.currentTimeMillis();
        return inProgress;
    }

    /**
     * Number of failed observations per computer for monitors that are not {@linkplain #isPeriodic() periodic}.
     * Only contains computers that are still going to be retried.
     */
    @GuardedBy("this")
    private transient Map<Computer, Integer> failures = new HashMap<>();

    @GuardedBy("this")
    private transient Future<?> retry;

    /**
     * Records which observations failed in the given run and schedules a retry for them, if there are retries left.
     * <p>
     * A computer that is connected but has no value counts as failed. Computers that are not connected
     * are not retried, they are checked when they connect.
     *
     * @param checked the computers that were monitored in this run, or null for all of them
     * @param data the data after this run
     */
    private synchronized void updateRetries(@CheckForNull Collection<Computer> checked, Map<Computer, T> data) {
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
        if (isPeriodic()) {
            failures.clear();
            return;
        }
        if (checked == null) {
            // a complete run starts over, e.g. because an agent connected
            failures.clear();
            checked = Arrays.asList(Jenkins.get().getComputers());
        }
        for (Computer c : checked) {
            if (c.getChannel() == null || data.get(c) != null) {
                failures.remove(c);
            } else {
                failures.merge(c, 1, Integer::sum);
            }
        }
        failures.values().removeIf(count -> count > MAX_RETRIES);
        if (failures.isEmpty()) {
            return;
        }
        int attempts = Collections.min(failures.values());
        long delay = RETRY_BASE_DELAY << (attempts - 1);
        LOGGER.log(Level.FINE, "Retrying {0} monitoring for {1} computer(s) in {2}ms", new Object[] {getDisplayName(), failures.size(), delay});
        retry = Timer.get().schedule(this::retryFailed, delay, TimeUnit.MILLISECONDS);
    }

    private void retryFailed() {
        List<Computer> todo = new ArrayList<>();
        synchronized (this) {
            failures.keySet().removeIf(c -> Jenkins.get().getComputer(c.getName()) != c);
            todo.addAll(failures.keySet());
        }
        if (!todo.isEmpty()) {
            triggerUpdate(todo);
        }
    }

    /**
     * Controls the time out of monitoring.
     */
    protected long getMonitoringTimeOut() {
        return TimeUnit.SECONDS.toMillis(30);
    }

    /**
     * Thread that monitors nodes, as well as the data structure to record
     * the result.
     */
    private final class Record extends Thread {
        /**
         * Last computed monitoring result.
         */
        private /*final*/ Map<Computer, T> data = Collections.emptyMap();

        private long timestamp;

        /**
         * The computers to monitor, or null for all of them.
         */
        private final @CheckForNull Collection<Computer> only;

        Record(@CheckForNull Collection<Computer> only) {
            super("Monitoring thread for " + getDisplayName() + " started on " + new Date());
            this.only = only;
        }

        @Override
        public void run() {
            try {
                long startTime = System.currentTimeMillis();
                String oldName = getName();
                if (only == null) {
                    data = monitor();
                } else {
                    Map<Computer, T> merged = new HashMap<>();
                    Record previous = record;
                    if (previous != null) {
                        merged.putAll(previous.data);
                    }
                    merged.putAll(monitor(only));
                    data = merged;
                }
                setName(oldName);

                timestamp = System.currentTimeMillis();
                record = this;
                updateRetries(only, data);

                LOGGER.log(Level.FINE, "Node monitoring {0} completed in {1}ms", new Object[] {getDisplayName(), System.currentTimeMillis() - startTime});
            } catch (InterruptedException x) {
                // interrupted by new one, fine
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING, "Unexpected node monitoring termination: " + getDisplayName(), t);
            } finally {
                synchronized (AbstractNodeMonitorDescriptor.this) {
                    if (inProgress == this)
                        inProgress = null;
                }
            }
        }
    }

    private static final Logger LOGGER = Logger.getLogger(AbstractNodeMonitorDescriptor.class.getName());
}

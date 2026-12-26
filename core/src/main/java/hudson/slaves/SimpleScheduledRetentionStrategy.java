/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi, Stephen Connolly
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

package hudson.slaves;

import static hudson.Util.fixNull;
import static java.util.logging.Level.INFO;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Computer;
import hudson.model.Descriptor;
import hudson.model.Queue;
import hudson.scheduler.CronTabList;
import hudson.util.FormValidation;
import java.io.InvalidObjectException;
import java.io.ObjectStreamException;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.jcip.annotations.GuardedBy;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;

/**
 * {@link RetentionStrategy} that controls the agent based on a schedule.
 *
 * @author Stephen Connolly
 * @since 1.275
 */
public class SimpleScheduledRetentionStrategy extends RetentionStrategy<SlaveComputer> {

    private static final Logger LOGGER = Logger.getLogger(SimpleScheduledRetentionStrategy.class.getName());

    private final String startTimeSpec;
    private transient CronTabList tabs;
    private transient long lastCheckedMinute = Long.MIN_VALUE;
    private transient long onlineUntilMinute = Long.MIN_VALUE;
    private final int upTimeMins;
    private final boolean keepUpWhenActive;

    /**
     * @param startTimeSpec the crontab entry to be parsed
     * @throws IllegalArgumentException if the crontab entry cannot be parsed
     */
    @DataBoundConstructor
    public SimpleScheduledRetentionStrategy(String startTimeSpec, int upTimeMins, boolean keepUpWhenActive) {
        this.startTimeSpec = startTimeSpec;
        this.keepUpWhenActive = keepUpWhenActive;
        this.tabs = CronTabList.create(startTimeSpec);
        this.upTimeMins = Math.max(1, upTimeMins);
    }

    public int getUpTimeMins() {
        return upTimeMins;
    }

    public boolean isKeepUpWhenActive() {
        return keepUpWhenActive;
    }

    public String getStartTimeSpec() {
        return startTimeSpec;
    }

    protected synchronized Object readResolve() throws ObjectStreamException {
        try {
            tabs = CronTabList.create(startTimeSpec);
            lastCheckedMinute = Long.MIN_VALUE;
            onlineUntilMinute = Long.MIN_VALUE;
        } catch (IllegalArgumentException e) {
            InvalidObjectException x = new InvalidObjectException(e.getMessage());
            x.initCause(e);
            throw x;
        }
        return this;
    }

    @Override
    public boolean isManualLaunchAllowed(final SlaveComputer c) {
        return isOnlineScheduled();
    }

    @Override
    public boolean isAcceptingTasks(SlaveComputer c) {
        return isOnlineScheduled();
    }

    @Override
    @GuardedBy("hudson.model.Queue.lock")
    public synchronized long check(final SlaveComputer c) {
        boolean shouldBeOnline = isOnlineScheduled();
        LOGGER.log(Level.FINE, "Checking computer {0} against schedule. online = {1}, shouldBeOnline = {2}",
                new Object[]{c.getName(), c.isOnline(), shouldBeOnline});
        if (shouldBeOnline && c.isOffline()) {
            LOGGER.log(INFO, "Trying to launch computer {0} as schedule says it should be on-line at "
                    + "this point in time", new Object[]{c.getName()});
            if (c.isLaunchSupported()) {
                Computer.threadPoolForRemoting.submit(() -> {
                    try {
                        c.connect(true).get();
                        if (c.isOnline()) {
                            LOGGER.log(INFO, "Launched computer {0} per schedule", new Object[]{c.getName()});
                        }
                        if (keepUpWhenActive && c.isOnline() && !c.isAcceptingTasks()) {
                            LOGGER.log(INFO,
                                    "Enabling new jobs for computer {0} as it has started its scheduled uptime",
                                    new Object[]{c.getName()});
                        }
                    } catch (InterruptedException | ExecutionException e) {
                    }
                });
            }
        } else if (!shouldBeOnline && c.isOnline()) {
            if (c.isLaunchSupported()) {
                if (keepUpWhenActive) {
                    if (!c.isIdle() && c.isAcceptingTasks()) {
                        LOGGER.log(INFO,
                                "Disabling new jobs for computer {0} as it has finished its scheduled uptime",
                                new Object[]{c.getName()});
                        return 0;
                    } else if (c.isIdle() && c.isAcceptingTasks()) {
                        Queue.runWithLock(() -> {
                            if (c.isIdle()) {
                                LOGGER.log(INFO, "Disconnecting computer {0} as it has finished its scheduled uptime",
                                        new Object[]{c.getName()});
                                c.disconnect(OfflineCause
                                        .create(Messages._SimpleScheduledRetentionStrategy_FinishedUpTime()));
                            }
                        });
                    } else if (c.isIdle() && !c.isAcceptingTasks()) {
                        Queue.runWithLock(() -> {
                            if (c.isIdle()) {
                                LOGGER.log(INFO, "Disconnecting computer {0} as it has finished all jobs running when "
                                        + "it completed its scheduled uptime", new Object[]{c.getName()});
                                c.disconnect(OfflineCause
                                        .create(Messages._SimpleScheduledRetentionStrategy_FinishedUpTime()));
                            }
                        });
                    }
                } else {
                    // no need to get the queue lock as the user has selected the break builds option!
                    LOGGER.log(INFO, "Disconnecting computer {0} as it has finished its scheduled uptime",
                            new Object[]{c.getName()});
                    c.disconnect(OfflineCause.create(Messages._SimpleScheduledRetentionStrategy_FinishedUpTime()));
                }
            }
        } else {
            c.setOfflineCause(new ScheduledOfflineCause());
        }
        return 0;
    }

    private synchronized boolean isOnlineScheduled() {
        return isOnlineScheduled(System.currentTimeMillis());
    }

    synchronized boolean isOnlineScheduled(long now) {
        long minute = Math.floorDiv(now, TimeUnit.MINUTES.toMillis(1));
        if (minute != lastCheckedMinute) {
            long firstMinute = minute - upTimeMins + 1;
            if (minute > lastCheckedMinute) {
                firstMinute = Math.max(firstMinute, lastCheckedMinute + 1);
            } else {
                onlineUntilMinute = Long.MIN_VALUE;
            }

            // The latest start also ends latest, so it alone determines whether a window is open.
            Calendar time = new GregorianCalendar();
            for (long candidate = minute; candidate >= firstMinute; candidate--) {
                time.setTimeInMillis(TimeUnit.MINUTES.toMillis(candidate));
                if (tabs.check(time)) {
                    onlineUntilMinute = candidate + upTimeMins;
                    break;
                }
            }
            lastCheckedMinute = minute;
        }
        return minute < onlineUntilMinute;
    }

    public static class ScheduledOfflineCause extends OfflineCause.SimpleOfflineCause {
        public ScheduledOfflineCause() {
            super(Messages._SimpleScheduledRetentionStrategy_ScheduledOfflineCause_displayName());
        }

        @NonNull
        @Override
        public String getComputerIcon() {
            return "symbol-computer-not-accepting";
        }

        @NonNull
        @Override
        public String getIcon() {
            return "symbol-trigger";
        }
    }

    @Extension @Symbol("schedule")
    public static class DescriptorImpl extends Descriptor<RetentionStrategy<?>> {
        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.SimpleScheduledRetentionStrategy_displayName();
        }

        /**
         * Performs syntax check.
         */
        public FormValidation doCheck(@QueryParameter String value) {
            try {
                String msg = CronTabList.create(fixNull(value)).checkSanity();
                if (msg != null)
                    return FormValidation.warning(msg);
                return FormValidation.ok();
            } catch (IllegalArgumentException e) {
                return FormValidation.error(e, e.getMessage());
            }
        }
    }
}

/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi, Thomas J. Black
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
import hudson.DescriptorExtensionList;
import hudson.Extension;
import hudson.ExtensionPoint;
import hudson.model.Computer;
import hudson.model.ComputerSet;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.model.Node;
import hudson.tasks.Publisher;
import hudson.util.DescriptorList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.export.Exported;
import org.kohsuke.stapler.export.ExportedBean;

/**
 * Extension point for managing and monitoring {@link Node}s.
 *
 * <h2>Views</h2>
 * <dl>
 * <dt>column.jelly</dt>
 * <dd>
 * Invoked from {@link ComputerSet} {@code index.jelly} to render a column.
 * The {@link NodeMonitor} instance is accessible through the "from" variable.
 * Also see {@link #getColumnCaption()}.
 *
 * <dt>config.jelly (optional)</dt>
 * <dd>
 * Configuration fragment to be displayed in {@code http://server/hudson/computer/configure}.
 * Used for configuring the threshold for taking nodes offline.
 * </dl>
 *
 * <h2>Persistence</h2>
 * <p>
 * {@link NodeMonitor}s are persisted via XStream.
 *
 * <h2>CasC</h2>
 * To be able to configure {@link NodeMonitor}s via JCasC, they should have a {@link org.kohsuke.stapler.DataBoundConstructor}
 *
 * @author Kohsuke Kawaguchi
 * @since 1.123
 */
@ExportedBean
public abstract class NodeMonitor implements ExtensionPoint, Describable<NodeMonitor> {
    /**
     * The smallest interval in minutes that can be configured for a periodic monitor.
     */
    static final int MIN_INTERVAL_MINUTES = 1;

    private volatile boolean ignored;

    /**
     * Configured interval between two monitoring runs, or null to use the default of the descriptor.
     * Only used if the descriptor {@linkplain AbstractNodeMonitorDescriptor#isPeriodic() is periodic}.
     */
    private volatile @CheckForNull Integer intervalMinutes;

    /**
     * Returns the name of the column to be added to {@link ComputerSet} index.jelly.
     *
     * @return
     *      null to not render a column. The convention is to use capitalization like "Foo Bar Zot".
     */
    @Exported
    public @CheckForNull String getColumnCaption() {
        return getDescriptor().getDisplayName();
    }

    @Override
    public AbstractNodeMonitorDescriptor<?> getDescriptor() {
        return (AbstractNodeMonitorDescriptor<?>) Jenkins.get().getDescriptorOrDie(getClass());
    }

    /**
     * Obtains the monitoring result currently available, or null if no data is available.
     */
    public Object data(Computer c) {
        return getDescriptor().get(c);
    }

    /**
     * Starts updating the data asynchronously.
     * If there's any previous updating activity going on, it'll be interrupted and aborted.
     *
     * @return
     *      {@link Thread} object that carries out the update operation.
     *      You can use this to interrupt the execution or waits for the completion.
     *      Always non-null
     * @since 1.232
     */
    public Thread triggerUpdate() {
        return getDescriptor().triggerUpdate();
    }

    /**
     * Obtains all the instances of {@link NodeMonitor}s that are alive.
     * @since 1.187
     */
    public static List<NodeMonitor> getAll() {
        return ComputerSet.getMonitors().toList();
    }

    /**
     * True if this monitoring shouldn't mark the agents offline.
     *
     * <p>
     * Many {@link NodeMonitor}s implement a logic that if the value goes above/below
     * a threshold, the agent will be marked offline as a preventive measure.
     * This flag controls that.
     *
     * <p>
     * Unlike {@link Publisher}, where the absence of an instance indicates that it's disengaged,
     * in {@link NodeMonitor} this boolean flag is used to indicate the disengagement, so that
     * monitors work in opt-out basis.
     */
    public boolean isIgnored() {
        return ignored;
    }

    @DataBoundSetter
    public void setIgnored(boolean ignored) {
        this.ignored = ignored;
    }

    /**
     * The interval in minutes configured for this monitor.
     *
     * @return the configured interval or {@code null} if the default of the descriptor is used
     * @see #getIntervalMillis()
     * @since TODO
     */
    public @CheckForNull Integer getIntervalMinutes() {
        return intervalMinutes;
    }

    /**
     * Configures how often this monitor is run. Has no effect if the descriptor
     * is not {@linkplain AbstractNodeMonitorDescriptor#isPeriodic() periodic}.
     *
     * @param intervalMinutes the interval in minutes, at least {@value #MIN_INTERVAL_MINUTES},
     *                        or {@code null} to use the default of the descriptor
     * @throws IllegalArgumentException if the interval is too small. Periodic monitors cannot be switched
     *                                  to run only when an agent connects.
     * @since TODO
     */
    @DataBoundSetter
    public void setIntervalMinutes(@CheckForNull Integer intervalMinutes) {
        if (intervalMinutes != null && intervalMinutes < MIN_INTERVAL_MINUTES) {
            throw new IllegalArgumentException("The interval must be at least " + MIN_INTERVAL_MINUTES + " minute(s) but was " + intervalMinutes);
        }
        this.intervalMinutes = intervalMinutes;
    }

    /**
     * The interval between two runs of this monitor.
     *
     * @return the interval in milliseconds, or a negative value if the monitor
     *         is {@linkplain AbstractNodeMonitorDescriptor#isPeriodic() not periodic} and only runs when an agent connects
     * @since TODO
     */
    public long getIntervalMillis() {
        AbstractNodeMonitorDescriptor<?> d = getDescriptor();
        if (!d.isPeriodic()) {
            return -1;
        }
        Integer minutes = intervalMinutes;
        return minutes != null ? TimeUnit.MINUTES.toMillis(minutes) : d.getDefaultInterval();
    }

    /**
     * All registered {@link NodeMonitor}s.
     * @deprecated as of 1.286.
     *      Use {@link #all()} for read access and {@link Extension} for registration.
     */
    @Deprecated
    public static final DescriptorList<NodeMonitor> LIST = new DescriptorList<>(NodeMonitor.class);

    /**
     * Returns all the registered {@link NodeMonitor} descriptors.
     */
    public static DescriptorExtensionList<NodeMonitor, Descriptor<NodeMonitor>> all() {
        return Jenkins.get().getDescriptorList(NodeMonitor.class);
    }
}

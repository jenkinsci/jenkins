/*
 * The MIT License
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

import hudson.Extension;
import hudson.model.AperiodicWork;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs the {@link NodeMonitor}s periodically.
 * <p>
 * The interval is configured per monitor, see {@link NodeMonitor#getIntervalMillis()}. Monitors whose descriptor
 * is not {@linkplain AbstractNodeMonitorDescriptor#isPeriodic() periodic} are never run from here, they are
 * only run when an agent connects, see {@link NodeMonitorUpdater}.
 * <p>
 * This work ticks once per minute, which is the granularity of the configurable interval, and starts every monitor
 * that has not completed a run for longer than its interval. That way a changed configuration takes effect without
 * any rescheduling.
 */
@Extension
public class NodeMonitorScheduler extends AperiodicWork {
    private static final long TICK = TimeUnit.MINUTES.toMillis(1);

    @Override
    public long getRecurrencePeriod() {
        return TICK;
    }

    @Override
    public long getInitialDelay() {
        return TICK;
    }

    @Override
    public AperiodicWork getNewInstance() {
        return this;
    }

    @Override
    protected void doAperiodicRun() {
        long now = System.currentTimeMillis();
        for (NodeMonitor monitor : NodeMonitor.getAll()) {
            try {
                long interval = monitor.getIntervalMillis();
                if (interval > 0 && now - monitor.getDescriptor().getTimestamp() >= interval) {
                    monitor.triggerUpdate();
                }
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Failed to schedule node monitor " + monitor.getClass().getName(), e);
            }
        }
    }

    private static final Logger LOGGER = Logger.getLogger(NodeMonitorScheduler.class.getName());
}

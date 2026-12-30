package jenkins.model.details;

import hudson.model.Result;
import hudson.model.Run;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import jenkins.model.CauseOfInterruption;
import jenkins.model.InterruptedBuildAction;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Displays why the given run was interrupted.
 * @since 2.596
 */
public class InterruptionDetail extends Detail {

    public InterruptionDetail(Run<?, ?> run) {
        super(run);
    }

    /**
     * Directly after {@link CauseDetail}.
     */
    @Override
    public int getOrder() {
        return Integer.MAX_VALUE - 1;
    }

    /**
     * The causes of interruption and how often each occurred, in the order they were recorded.
     * Causes are merged by type and description, as not every {@link CauseOfInterruption} implements
     * {@link Object#equals(Object)}.
     *
     * @return empty if the run is in progress or succeeded, as the run recovered from any interruption it recorded
     */
    @Restricted(NoExternalUse.class)
    public Collection<Interruption> getInterruptions() {
        Run<?, ?> run = (Run<?, ?>) getObject();
        if (run.isBuilding() || run.getResult() == Result.SUCCESS) {
            return Collections.emptyList();
        }

        Map<Key, Interruption> interruptions = new LinkedHashMap<>();
        for (InterruptedBuildAction action : run.getActions(InterruptedBuildAction.class)) {
            for (CauseOfInterruption cause : action.getCauses()) {
                interruptions.merge(
                        new Key(cause.getClass(), cause.getShortDescription()),
                        new Interruption(cause, 1),
                        (existing, added) -> new Interruption(existing.getCause(), existing.getCount() + 1));
            }
        }
        return interruptions.values();
    }

    private record Key(Class<?> type, String description) {
    }

    @Restricted(NoExternalUse.class)
    public static final class Interruption {

        private final CauseOfInterruption cause;

        private final int count;

        private Interruption(CauseOfInterruption cause, int count) {
            this.cause = cause;
            this.count = count;
        }

        public CauseOfInterruption getCause() {
            return cause;
        }

        public int getCount() {
            return count;
        }
    }
}

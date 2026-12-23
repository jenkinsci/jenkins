package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.AbstractBuild;
import hudson.model.Run;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Displays the duration of the given run, or, if the run has completed, shows the total time it took to execute
 */
public class DurationDetail extends Detail {

    public DurationDetail(Run<?, ?> run) {
        super(run);
    }

    @Override
    public @NonNull Verbosity getVerbosity() {
        return Verbosity.BOTH;
    }

    /**
     * The build to show the node of, or {@code null} for a run that is not tied to a single node,
     * such as a Pipeline build, which can use several agents or none.
     */
    @Restricted(NoExternalUse.class)
    public @CheckForNull AbstractBuild<?, ?> getBuild() {
        return getObject() instanceof AbstractBuild<?, ?> build ? build : null;
    }
}

package jenkins.model.annotations;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.ExtensionPoint;
import hudson.model.Actionable;
import java.util.List;

/**
 * Creates the {@link Annotation}s of a job, build or other {@link Actionable}.
 * <p>
 * {@link #createFor} is called each time a page shows the annotations, so it should be quick
 * and return an empty list when there is nothing to show.
 *
 * @param <T> the type of object the factory creates annotations for
 * @since TODO
 */
public abstract class AnnotationFactory<T extends Actionable> implements ExtensionPoint {

    public abstract Class<T> type();

    public abstract @NonNull List<? extends Annotation> createFor(@NonNull T target);

    public static ExtensionList<AnnotationFactory> all() {
        return ExtensionList.lookup(AnnotationFactory.class);
    }

}

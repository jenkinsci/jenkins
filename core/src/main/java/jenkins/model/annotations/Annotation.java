/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package jenkins.model.annotations;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Actionable;
import hudson.model.ModelObject;
import java.util.Locale;
import jenkins.management.Badge;
import org.jenkins.ui.icon.IconSpec;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Something about a job or a build that its users should notice, such as a secret passed to a step insecurely,
 * the identified cause of a failure, or a branch that no longer exists.
 * The overviews of the new job and build pages show the annotations of the object they display in a card of their own.
 * <p>
 * An annotation whose details are on another page can link to it with {@link #getLink()}.
 * For more than a link, an annotation can have a {@code description.jelly} view, shown under its display name,
 * for example to list what is affected or to link to documentation.
 *
 * @see AnnotationFactory
 * @since 2.596
 */
public abstract class Annotation implements ModelObject, IconSpec {

    private final Actionable object;

    protected Annotation(@NonNull Actionable object) {
        this.object = object;
    }

    /**
     * @return the job, build or other object the annotation is about
     */
    public @NonNull Actionable getObject() {
        return object;
    }

    /**
     * @return a one-line summary of the annotation
     */
    @Override
    public abstract @NonNull String getDisplayName();

    /**
     * @return the URL of a page with the details of the annotation, which its display name links to,
     *     or {@code null} for no link
     */
    public @CheckForNull String getLink() {
        return null;
    }

    /**
     * @return how serious the annotation is, {@link Badge.Severity#WARNING} by default
     */
    public @NonNull Badge.Severity getSeverity() {
        return Badge.Severity.WARNING;
    }

    /**
     * @return the icon of the annotation, which depends on its {@link #getSeverity()} by default
     */
    @Override
    public @NonNull String getIconClassName() {
        return switch (getSeverity()) {
            case DANGER -> "symbol-error";
            case WARNING -> "symbol-warning-outline";
            case INFO -> "symbol-information-circle";
        };
    }

    /**
     * @return the severity of the annotation as text, for users who do not see its icon and color
     */
    @Restricted(NoExternalUse.class)
    public @NonNull String getSeverityDisplayName() {
        return switch (getSeverity()) {
            case DANGER -> Messages.Annotation_Severity_Danger();
            case WARNING -> Messages.Annotation_Severity_Warning();
            case INFO -> Messages.Annotation_Severity_Info();
        };
    }

    @Restricted(NoExternalUse.class)
    public @NonNull String getSeverityColorClass() {
        return "jenkins-!-" + getSeverity().name().toLowerCase(Locale.ROOT) + "-color";
    }
}

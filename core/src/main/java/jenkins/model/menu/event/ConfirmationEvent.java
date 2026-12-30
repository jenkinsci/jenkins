package jenkins.model.menu.event;

import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.stapler.export.Exported;
import org.kohsuke.stapler.export.ExportedBean;

/**
 * When clicked, a dialog will pop up for confirmation.
 * e.g. Delete item.
 */
@ExportedBean
@Restricted(Beta.class)
public final class ConfirmationEvent implements Event {

    private final String title;

    private final String description;

    private final String postTo;

    private final String okText;

    private final String cancelText;

    private ConfirmationEvent(String title, String description, String postTo) {
        this(title, description, postTo, null, null);
    }

    private ConfirmationEvent(String title, String description, String postTo, String okText, String cancelText) {
        this.title = title;
        this.description = description;
        this.postTo = postTo;
        this.okText = okText;
        this.cancelText = cancelText;
    }

    /**
     * Create a confirmation event.
     *
     * <p>The {@code title} is rendered as plain text in the dialog, any HTML
     * in it will be escaped.
     *
     * @param title title of the dialog, rendered as plain text.
     * @param postTo url that the action should be submitted to, e.g. {@code doDelete}.
     * @since 2.560
     */
    public static ConfirmationEvent of(String title, String postTo) {
        return new ConfirmationEvent(title, null, postTo);
    }

    /**
     * Create a confirmation event.
     *
     * <p>Both {@code title} and {@code description} are rendered as plain text in the
     * dialog, any HTML in either will be escaped, not interpreted.
     *
     * @param title title of the dialog, rendered as plain text.
     * @param description additional contextual information about what is being confirmed,
     *                    rendered as plain text.
     * @param postTo url that the action should be submitted to, e.g. {@code doDelete}.
     * @since 2.560
     */
    public static ConfirmationEvent of(String title, String description, String postTo) {
        return new ConfirmationEvent(title, description, postTo);
    }

    /**
     * Returns a copy of this event with custom labels for the dialog's buttons.
     *
     * @param okText label of the button that confirms the action, or {@code null} for the default.
     * @param cancelText label of the button that dismisses the dialog, or {@code null} for the default.
     * @since 2.596
     */
    public ConfirmationEvent withButtonText(String okText, String cancelText) {
        return new ConfirmationEvent(title, description, postTo, okText, cancelText);
    }

    @Exported
    public String getTitle() {
        return title;
    }

    @Exported
    public String getDescription() {
        return description;
    }

    @Exported
    public String getPostTo() {
        return postTo;
    }

    @Exported
    public String getOkText() {
        return okText;
    }

    @Exported
    public String getCancelText() {
        return cancelText;
    }
}

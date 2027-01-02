package hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.DownloadService;
import hudson.model.RootAction;
import hudson.model.UpdateSite;
import hudson.model.UpdateSiteTest;
import hudson.util.FormValidation;
import hudson.util.HttpResponses;
import hudson.util.Retrier;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import org.htmlunit.Page;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.xml.sax.SAXException;

@WithJenkins
class PluginManagerCheckUpdateCenterTest {

    private final LogRecorder logging = new LogRecorder();

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    /**
     * Check if the page contains the right message after checking an update site with an url that returns a 502 error code.
     * @throws Exception If there are errors managing the web elements.
     */
    @Test
    void updateSiteReturn502Test() throws Exception {
        checkUpdateSite(Jenkins.get().getRootUrl() + "updateSite502/getJson", "IOException: Server returned HTTP response code: 502 for URL", false);
    }

    /**
     * Check if the page contains the right message after checking an update site with an url that returns a wrong json.
     * @throws Exception If there are errors managing the web elements.
     */
    @Test
    void updateSiteWrongJsonTest() throws Exception {
        checkUpdateSite(Jenkins.get().getRootUrl() + "updateSiteWrongJson/getJson", "JSONException: Unquotted string 'wrongjson'", false);
    }

    /**
     * Check if the page contains the right message after checking an update site that returns a well defined json.
     * @throws Exception If there are errors managing the web elements.
     */
    @Test
    void updateSiteRightJsonTest() throws Exception {
        // Save the actual value to leave it so, when the test finish, just in case it is needed for other tests
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            //Avoid CertPathValidatorException: Algorithm constraints check failed on signature algorithm: MD5withRSA
            DownloadService.signatureCheck = false;
            // Have to end in update-center.json or it fails. See UpdateSite#getMetadataUrlForDownloadable
            checkUpdateSite(Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json", "", true);
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    /**
     * Checks if the message to activate the warnings is written in the log when the log level is higher than WARNING
     * and the attempts higher than 1.
     * @throws Exception See {@link #updateSiteWrongJsonTest()}
     */
    @Test
    void changeLogLevelInLog() throws Exception {
        Logger pmLogger = Logger.getLogger(PluginManager.class.getName());
        Logger rLogger = Logger.getLogger(Retrier.class.getName());

        // save current level (to avoid interfering other tests)
        Level pmLevel = pmLogger.getLevel();
        Level rLevel = rLogger.getLevel();
        int attempts = PluginManager.CHECK_UPDATE_ATTEMPTS;

        try {
            // set level to record
            pmLogger.setLevel(Level.SEVERE);
            rLogger.setLevel(Level.SEVERE);

            // check with more than 1 attempt and level > WARNING
            PluginManager.CHECK_UPDATE_ATTEMPTS = 2;
            updateSiteWrongJsonTest();

            // the messages has been recorded in the log
            assertThat(logging, LogRecorder.recorded(is(Messages.PluginManager_UpdateSiteChangeLogLevel(Retrier.class.getName()))));
        } finally {
            // restore level and attempts
            pmLogger.setLevel(pmLevel);
            rLogger.setLevel(rLevel);
            PluginManager.CHECK_UPDATE_ATTEMPTS = attempts;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerContinuesAfterFailingUpdateSite() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            UpdateSite working = new UpdateSite("WorkingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json");
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("BrokenUpdateSite", Jenkins.get().getRootUrl() + "updateSite502/getJson"));
            Jenkins.get().getUpdateCenter().getSites().add(working);

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            assertNotNull(working.getData(), "the update site after the failing one is checked too");
            // With more than one update site configured, the failing one is named
            assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                    containsString(Messages.PluginManager_CheckUpdateServerError("BrokenUpdateSite: IOException: Server returned HTTP response code: 502")));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerReportsEveryFailingUpdateSite() throws Exception {
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("BrokenUpdateSite", Jenkins.get().getRootUrl() + "updateSite502/getJson"));
        Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("WrongJsonUpdateSite", Jenkins.get().getRootUrl() + "updateSiteWrongJson/getJson"));

        Jenkins.get().getPluginManager().doCheckUpdatesServer();

        // each message names its update site
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(), allOf(
                containsString("BrokenUpdateSite: IOException: Server returned HTTP response code: 502"),
                containsString("WrongJsonUpdateSite: JSONException: Unquotted string 'wrongjson'")));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerContinuesAfterFailingDownloadable() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("WorkingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            // Both downloadables fail, so whichever of them comes first, the other one is only updated if the check continues
            FirstFailingDownloadable first = ExtensionList.lookupSingleton(FirstFailingDownloadable.class);
            SecondFailingDownloadable second = ExtensionList.lookupSingleton(SecondFailingDownloadable.class);
            IncompatibleDownloadable incompatible = ExtensionList.lookupSingleton(IncompatibleDownloadable.class);
            CheckedExceptionDownloadable checked = ExtensionList.lookupSingleton(CheckedExceptionDownloadable.class);
            assertTrue(first.updated);
            assertTrue(second.updated);
            assertTrue(incompatible.updated);
            assertTrue(checked.updated);
            // Each exception is shown with its downloadable, and as the plain text it was thrown with
            assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(), allOf(
                    containsString(first.getId() + ": IOException: first downloadable failed"),
                    containsString(second.getId() + ": IOException: second downloadable failed: <b> & 'c'"),
                    containsString(incompatible.getId() + ": NoClassDefFoundError: missing/PluginClass"),
                    containsString(checked.getId() + ": URISyntaxException: not declared: input"),
                    // An anonymous class has no simple name, so its full name is shown
                    containsString(ExtensionList.lookupSingleton(AnonymousExceptionDownloadable.class).getId()
                            + ": hudson.PluginManagerCheckUpdateCenterTest$AnonymousExceptionDownloadable$1: timeout"),
                    // An exception without a message is shown by its class name, not followed by "null"
                    containsString(ExtensionList.lookupSingleton(NoMessageDownloadable.class).getId() + ": IOException"),
                    not(containsString("IOException: null"))));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerContinuesAfterUpdateSiteReturnsError() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            String url = Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json";
            UpdateSite badSignature = new SignatureCheckingUpdateSite("BadSignatureUpdateSite", url);
            UpdateSite working = new UpdateSite("WorkingUpdateSite", url);
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(badSignature);
            Jenkins.get().getUpdateCenter().getSites().add(working);

            // A failed signature check is returned as an error, not thrown
            assertThat(badSignature.updateDirectlyNow().kind, is(FormValidation.Kind.ERROR));

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            assertNotNull(working.getData(), "the update site after the failing one is checked too");
            assertTrue(ExtensionList.lookupSingleton(WorkingDownloadable.class).updated, "the downloadables are updated too");
            // The message is plain text, so the quotes around the site name are not shown as HTML entities
            assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(), allOf(
                    containsString("BadSignatureUpdateSite: Signature verification failed in update site 'BadSignatureUpdateSite'"),
                    not(containsString("&#"))));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerShowsIdenticalMessagesOnce() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("WorkingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            String error = Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters();
            assertThat(error, containsString("same warning"));
            assertEquals(error.indexOf("same warning"), error.lastIndexOf("same warning"), "the warning is shown once");
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerStopsWhenInterrupted() throws Exception {
        RecordingUpdateSite later = new RecordingUpdateSite("LaterUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json");
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(new InterruptingUpdateSite("InterruptingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));
        Jenkins.get().getUpdateCenter().getSites().add(later);

        boolean interrupted;
        try {
            Jenkins.get().getPluginManager().checkUpdatesServerNow();
        } finally {
            // clear the flag in any case, so the rest of the test runs normally
            interrupted = Thread.interrupted();
        }

        assertTrue(interrupted, "the interrupt flag is kept");
        assertFalse(later.checked, "the update sites after the interruption are not checked");
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(), allOf(
                containsString("InterruptingUpdateSite: interrupting site failed"),
                containsString(Messages.PluginManager_CheckUpdateServerInterrupted())));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerStopsOnInterruptedException() throws Exception {
        checkUpdatesServerStopsOn(new InterruptedExceptionUpdateSite("InterruptedUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json", false));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerStopsOnWrappedInterruptedException() throws Exception {
        checkUpdatesServerStopsOn(new InterruptedExceptionUpdateSite("InterruptedUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json", true));
    }

    private void checkUpdatesServerStopsOn(UpdateSite interruptedSite) throws Exception {
        RecordingUpdateSite later = new RecordingUpdateSite("LaterUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json");
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(interruptedSite);
        Jenkins.get().getUpdateCenter().getSites().add(later);

        boolean interrupted;
        try {
            Jenkins.get().getPluginManager().checkUpdatesServerNow();
        } finally {
            interrupted = Thread.interrupted();
        }

        // Throwing InterruptedException clears the interrupt flag, so the check sets it again and stops
        assertTrue(interrupted, "the interrupt flag is set again");
        assertFalse(later.checked, "the update sites after the interruption are not checked");
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                containsString(Messages.PluginManager_CheckUpdateServerInterrupted()));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerIgnoresInterruptsOfOtherThreads() throws Exception {
        // An InterruptedException deeper in the cause chain, here from a worker thread, does not interrupt the check
        checkUpdatesServerContinuesAfter(new CauseChainUpdateSite("OtherThreadUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));
    }

    private void checkUpdatesServerContinuesAfter(UpdateSite failingSite) throws Exception {
        RecordingUpdateSite later = new RecordingUpdateSite("LaterUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json");
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(failingSite);
        Jenkins.get().getUpdateCenter().getSites().add(later);

        boolean interrupted;
        try {
            Jenkins.get().getPluginManager().checkUpdatesServerNow();
        } finally {
            interrupted = Thread.interrupted();
        }

        assertFalse(interrupted, "the check thread is not interrupted");
        assertTrue(later.checked, "the update site after the failing one is checked too");
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                not(containsString(Messages.PluginManager_CheckUpdateServerInterrupted())));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerShowsTheKindOfAFailureWithoutText() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("WorkingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                    is(Messages.PluginManager_CheckUpdateServerError("ERROR")));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerDoesNotKeepAStaleResultAfterAnError() throws Exception {
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getPluginManager().doCheckUpdatesServer();
        assertNull(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(), "the check without update sites succeeds");

        Jenkins.get().getUpdateCenter().getSites().add(new ErrorUpdateSite("ErrorUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));
        assertThrows(StackOverflowError.class, () -> Jenkins.get().getPluginManager().doCheckUpdatesServer());

        // An Error escapes the check, but the plugin manager does not keep showing the previous success
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                is(Messages.PluginManager_CheckUpdateServerError(Messages.PluginManager_UnexpectedException())));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerRequestEndsWithoutInterrupt() throws Exception {
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(new InterruptedExceptionUpdateSite("InterruptedUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json", false));

        boolean interrupted;
        try {
            Jenkins.get().getPluginManager().doCheckUpdatesServer();
        } finally {
            interrupted = Thread.interrupted();
        }

        // The request thread has to write the response, so it does not stay interrupted, and the error still says what happened
        assertFalse(interrupted, "the request thread is not left interrupted");
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                containsString(Messages.PluginManager_CheckUpdateServerInterrupted()));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerReportsSingleFailureWithoutMessage() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("WorkingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            // Its HTML is shown as text, not as "null"
            assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                    is(Messages.PluginManager_CheckUpdateServerError("custom warning")));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerReportsThrownFormValidation() throws Exception {
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(new ThrowingUpdateSite("ThrowingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

        Jenkins.get().getPluginManager().doCheckUpdatesServer();

        // A thrown FormValidation is a failure already: no class name in front, and its message is not escaped twice
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                is(Messages.PluginManager_CheckUpdateServerError("It's broken")));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerReportsThrownOkAsFailure() throws Exception {
        Jenkins.get().getUpdateCenter().getSites().clear();
        Jenkins.get().getUpdateCenter().getSites().add(new ThrowingOkUpdateSite("ThrowingOkUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

        Jenkins.get().getPluginManager().doCheckUpdatesServer();

        // A thrown FormValidation is a failure whatever its kind, so the check does not count as a success
        assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                is(Messages.PluginManager_CheckUpdateServerError("FormValidation: OK")));
    }

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerLeavesOutHiddenDetails() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        try {
            DownloadService.signatureCheck = false;
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(new UpdateSite("WorkingUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json"));

            Jenkins.get().getPluginManager().doCheckUpdatesServer();

            // The details link and the stack trace of FormValidation.warning(Throwable, String) are hidden in the page, so they are left out
            assertThat(Jenkins.get().getPluginManager().getLastErrorCheckUpdateCenters(),
                    is(Messages.PluginManager_CheckUpdateServerError("metadata is stale")));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
        }
    }

    /**
     * Check the update site.
     * @param urlUpdateSite If null, use the default update site, otherwise, use this update site.
     * @param message The message that should exist or not in the page after checking the update site.
     * @param isSuccess If true, test that PluginManager.CheckUpdateServerError + message doesn't exist in the page.
     *                  If false, test that PluginManager.CheckUpdateServerError + message exists in the page.
     * @throws IOException If an exception is thrown using the UI.
     * @throws SAXException If an exception is thrown using the UI.
     */
    private void checkUpdateSite(String urlUpdateSite, String message, boolean isSuccess) throws IOException, SAXException {
        // Capture log messages in the plugin manager and the retrier without changing the level of each logger
        logging.record(PluginManager.class, Logger.getLogger(PluginManager.class.getName()).getLevel());
        logging.record(Retrier.class, Logger.getLogger(Retrier.class.getName()).getLevel()).capture(50);


        Jenkins.get().getUpdateCenter().getSites().clear();
        UpdateSite us = new UpdateSite("CustomUpdateSite", urlUpdateSite);
        Jenkins.get().getUpdateCenter().getSites().add(us);

        JenkinsRule.WebClient wc = j.createWebClient();
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
        HtmlPage p = wc.goTo("pluginManager");
        Page pageAfterClick = PluginManagerUtil.getCheckForUpdatesButton(p).click();
        String page = pageAfterClick.getWebResponse().getContentAsString();

        // Check what is shown in the web page
        assertNotEquals(isSuccess, page.contains(Messages.PluginManager_CheckUpdateServerError(message)));

        // Check the logs (attempted CHECK_UPDATE_ATTEMPTS times). The second argument, the exception does't matter to test the message in the log
        assertNotEquals(isSuccess, logging.getMessages().stream().anyMatch(m -> m.contains(Messages.PluginManager_UpdateSiteError(PluginManager.CHECK_UPDATE_ATTEMPTS, ""))));
    }

    /**
     * An update site that always checks the signature of its data, whatever {@link DownloadService#signatureCheck} is set to.
     */
    private static final class SignatureCheckingUpdateSite extends UpdateSite {
        SignatureCheckingUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() throws IOException {
            return updateDirectlyNow(true);
        }
    }

    /**
     * An update site that fails by throwing a {@link FormValidation}, which is an {@link IOException}.
     */
    private static final class ThrowingUpdateSite extends UpdateSite {
        ThrowingUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() throws IOException {
            throw FormValidation.error("It's broken");
        }
    }

    /**
     * An update site that throws {@link InterruptedException} without declaring it, as code in another JVM language may,
     * or wrapped in an {@link IOException}.
     */
    private static final class InterruptedExceptionUpdateSite extends UpdateSite {
        private final boolean wrapped;

        InterruptedExceptionUpdateSite(String id, String url, boolean wrapped) {
            super(id, url);
            this.wrapped = wrapped;
        }

        @Override
        public FormValidation updateDirectlyNow() throws IOException {
            if (wrapped) {
                throw new IOException(new InterruptedException("stopped"));
            }
            throw PluginManagerCheckUpdateCenterTest.<RuntimeException>sneakyThrow(new InterruptedException("stopped"));
        }
    }

    /**
     * An update site that fails with an {@link InterruptedException} of another thread deep in the cause chain.
     */
    private static final class CauseChainUpdateSite extends UpdateSite {
        CauseChainUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() throws IOException {
            throw new IOException(new ExecutionException(new InterruptedException("worker thread interrupted")));
        }
    }

    @TestExtension("checkUpdatesServerShowsTheKindOfAFailureWithoutText")
    public static final class HiddenOnlyDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() {
            // A failure whose HTML shows no text
            return FormValidation.respond(FormValidation.Kind.ERROR, "<div/>");
        }
    }

    /**
     * An update site that fails with an {@link Error} that the check does not handle per item.
     */
    private static final class ErrorUpdateSite extends UpdateSite {
        ErrorUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() {
            throw new StackOverflowError("deep recursion in a plugin");
        }
    }

    /**
     * An update site that only records that it was checked.
     */
    private static final class RecordingUpdateSite extends UpdateSite {
        private boolean checked;

        RecordingUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() {
            checked = true;
            return FormValidation.ok();
        }
    }

    /**
     * An update site that throws {@link FormValidation#ok()}, which is still a failure because it is thrown.
     */
    private static final class ThrowingOkUpdateSite extends UpdateSite {
        ThrowingOkUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() throws IOException {
            throw FormValidation.ok();
        }
    }

    /**
     * An update site that interrupts the current thread and fails while it is checked.
     */
    private static final class InterruptingUpdateSite extends UpdateSite {
        InterruptingUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() {
            Thread.currentThread().interrupt();
            return FormValidation.error("interrupting site failed");
        }
    }

    @TestExtension("checkUpdatesServerLeavesOutHiddenDetails")
    public static final class WarningWithDetailsDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() {
            return FormValidation.warning(new IOException("boom"), "metadata is stale");
        }
    }

    @TestExtension("checkUpdatesServerReportsSingleFailureWithoutMessage")
    public static final class WarningWithoutMessageDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() {
            // respond() leaves getMessage() null
            return FormValidation.respond(FormValidation.Kind.WARNING, "<i>custom warning</i>");
        }
    }

    @TestExtension("checkUpdatesServerShowsIdenticalMessagesOnce")
    public static final class FirstWarningDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() {
            return FormValidation.warning("same warning");
        }
    }

    @TestExtension("checkUpdatesServerShowsIdenticalMessagesOnce")
    public static final class SecondWarningDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() {
            return FormValidation.warning("same warning");
        }
    }

    @TestExtension("checkUpdatesServerContinuesAfterUpdateSiteReturnsError")
    public static final class WorkingDownloadable extends DownloadService.Downloadable {
        private boolean updated;

        @Override
        public FormValidation updateNow() {
            updated = true;
            return FormValidation.ok();
        }
    }

    @TestExtension("checkUpdatesServerContinuesAfterFailingDownloadable")
    public static final class FirstFailingDownloadable extends DownloadService.Downloadable {
        private boolean updated;

        @Override
        public FormValidation updateNow() throws IOException {
            updated = true;
            throw new IOException("first downloadable failed");
        }
    }

    @TestExtension("checkUpdatesServerContinuesAfterFailingDownloadable")
    public static final class AnonymousExceptionDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() throws IOException {
            throw new IOException("timeout") {
            };
        }
    }

    @TestExtension("checkUpdatesServerContinuesAfterFailingDownloadable")
    public static final class NoMessageDownloadable extends DownloadService.Downloadable {
        @Override
        public FormValidation updateNow() throws IOException {
            throw new IOException();
        }
    }

    @TestExtension("checkUpdatesServerContinuesAfterFailingDownloadable")
    public static final class CheckedExceptionDownloadable extends DownloadService.Downloadable {
        private boolean updated;

        @Override
        public FormValidation updateNow() {
            updated = true;
            // A checked exception that updateNow() does not declare, as code in another JVM language may throw
            throw PluginManagerCheckUpdateCenterTest.<RuntimeException>sneakyThrow(new URISyntaxException("input", "not declared"));
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T sneakyThrow(Throwable t) throws T {
        throw (T) t;
    }

    @TestExtension("checkUpdatesServerContinuesAfterFailingDownloadable")
    public static final class IncompatibleDownloadable extends DownloadService.Downloadable {
        private boolean updated;

        @Override
        public FormValidation updateNow() {
            updated = true;
            // What a downloadable of a plugin that does not match the installed core throws
            throw new NoClassDefFoundError("missing/PluginClass");
        }
    }

    @TestExtension("checkUpdatesServerContinuesAfterFailingDownloadable")
    public static final class SecondFailingDownloadable extends DownloadService.Downloadable {
        private boolean updated;

        @Override
        public FormValidation updateNow() throws IOException {
            updated = true;
            throw new IOException("second downloadable failed: <b> & 'c'");
        }
    }

    @TestExtension({"updateSiteReturn502Test", "checkUpdatesServerContinuesAfterFailingUpdateSite", "checkUpdatesServerReportsEveryFailingUpdateSite"})
    public static final class FailingWith502UpdateCenterAction implements RootAction {

        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Update Site returning 502";
        }

        @Override
        public String getUrlName() {
            return "updateSite502";
        }

        public HttpResponse doGetJson(StaplerRequest2 request) {
            return HttpResponses.error(502, "Gateway error");
        }
    }

    @TestExtension({"updateSiteWrongJsonTest", "changeLogLevelInLog", "checkUpdatesServerReportsEveryFailingUpdateSite"})
    public static final class FailingWithWrongJsonUpdateCenterAction implements RootAction {

        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Update Site returning wrong json";
        }

        @Override
        public String getUrlName() {
            return "updateSiteWrongJson";
        }

        public void doGetJson(StaplerRequest2 request, StaplerResponse2 response) throws IOException {
            response.setContentType("text/json");
            response.setStatus(200);
            response.getWriter().append("{wrongjson}");
        }
    }

    @TestExtension({"updateSiteRightJsonTest", "checkUpdatesServerContinuesAfterFailingUpdateSite", "checkUpdatesServerContinuesAfterFailingDownloadable",
            "checkUpdatesServerContinuesAfterUpdateSiteReturnsError", "checkUpdatesServerShowsIdenticalMessagesOnce",
            "checkUpdatesServerReportsSingleFailureWithoutMessage", "checkUpdatesServerLeavesOutHiddenDetails",
            "checkUpdatesServerShowsTheKindOfAFailureWithoutText"})
    public static final class ReturnRightJsonUpdateCenterAction implements RootAction {

        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Update Site returning right json";
        }

        @Override
        public String getUrlName() {
            return "updateSiteRightJson";
        }

        // The url has to end in update-center.json. See: UpdateSite#getMetadataUrlForDownloadable
        public void doDynamic(StaplerRequest2 staplerRequest, StaplerResponse2 staplerResponse) throws ServletException, IOException {
            staplerResponse.setContentType("text/json");
            staplerResponse.setStatus(200);
            staplerResponse.serveFile(staplerRequest,  UpdateSiteTest.extract("update-center.json"));
        }
    }

    /**
     * Tests that when an update site returns a WARNING (e.g., from disableAllUpdates),
     * the PluginManager.checkUpdatesServer() continues to tool metadata updates
     * and returns the warning (not an error).
     *
     * This test verifies the fix for the issue where update site WARNINGs would
     * cause checkUpdatesServer() to return early, preventing tool installer metadata
     * from being refreshed. The fixed code continues past WARNINGs and processes
     * all Downloadables before returning.
     *
     * Note: While we register a TestDownloadable to demonstrate the pattern, we cannot
     * reliably assert its updateNow() was called due to the complexity of mocking
     * update site metadata responses that Downloadable.updateNow() expects. However,
     * the fact that checkUpdatesServer() returns WARNING (not ERROR or OK) proves:
     * 1. No ERROR was encountered
     * 2. The method executed both loops (sites and downloadables) completely
     * 3. The WARNING was kept and returned
     *
     * This is sufficient to verify the warning-continuation behavior.
     */
    @Test
    void warningFromUpdateSiteDoesNotBlockToolMetadata() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateSite = UpdateSite.neverUpdate;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;

        // Reset the recorder before starting
        TestDownloadableRecorder.reset();

        try {
            // Disable signature check for test data
            DownloadService.signatureCheck = false;
            // Ensure neverUpdate is off so normal updates can proceed
            UpdateSite.neverUpdate = false;
            DownloadService.neverUpdate = false;

            // Verify our test Downloadable is registered
            boolean found = false;
            for (DownloadService.Downloadable d : DownloadService.Downloadable.all()) {
                if (d instanceof TestDownloadableRecorder) {
                    found = true;
                    break;
                }
            }
            assertThat("TestDownloadableRecorder should be registered via @TestExtension", found, is(true));

            // Set up a working update site using the existing test extension
            Jenkins.get().getUpdateCenter().getSites().clear();
            UpdateSite us = new UpdateSite("test-site", Jenkins.get().getRootUrl() + "updateSiteWarningTest/update-center.json");
            Jenkins.get().getUpdateCenter().getSites().add(us);

            // Seed the cache
            assertThat(us.updateDirectly(false).get().kind, is(hudson.util.FormValidation.Kind.OK));

            // Enable disableAllUpdates to make updateDirectlyNow return WARNING
            UpdateSite.disableAllUpdates = true;

            // Directly call the PluginManager's check updates method via reflection
            java.lang.reflect.Method method = PluginManager.class.getDeclaredMethod("checkUpdatesServer");
            method.setAccessible(true);
            hudson.util.FormValidation result = (hudson.util.FormValidation) method.invoke(j.jenkins.getPluginManager());

            // Verify the method returned WARNING from the update site
            assertThat("Should return WARNING from update site", result.kind, is(hudson.util.FormValidation.Kind.WARNING));
            assertThat("Warning should mention disableAllUpdates", result.getMessage().contains("disableAllUpdates"), is(true));

            // CRITICAL: Verify that Downloadable.updateNow() was actually called
            // This definitively proves the method continued past the update site WARNING
            assertThat("Downloadable.updateNow() must be called at least once, proving continuation past WARNING",
                TestDownloadableRecorder.CALL_COUNT.get() >= 1, is(true));
            assertThat("Downloadable must have been called",
                TestDownloadableRecorder.wasCalled, is(true));

        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            UpdateSite.neverUpdate = oldValueNeverUpdateSite;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
        }
    }

    /**
     * Tests that a WARNING from an earlier Downloadable is preserved and returned
     * even when subsequent Downloadables return OK.
     */
    @Test
    void warningFromDownloadableSurvivesSubsequentSuccess() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateSite = UpdateSite.neverUpdate;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;

        // Reset test downloadables
        AWarningDownloadable.reset();
        OkDownloadable.reset();

        try {
            DownloadService.signatureCheck = false;
            UpdateSite.neverUpdate = false;
            DownloadService.neverUpdate = false;

            // Set up one update site that returns OK
            Jenkins.get().getUpdateCenter().getSites().clear();
            UpdateSite us = new UpdateSite("test-site", Jenkins.get().getRootUrl() + "multiResultTest/update-center.json");
            Jenkins.get().getUpdateCenter().getSites().add(us);
            assertThat(us.updateDirectly(false).get().kind, is(hudson.util.FormValidation.Kind.OK));

            // Don't enable disableAllUpdates - we'll use test Downloadables with different responses

            // Call checkUpdatesServer - AWarningDownloadable returns WARNING, OkDownloadable returns OK
            java.lang.reflect.Method method = PluginManager.class.getDeclaredMethod("checkUpdatesServer");
            method.setAccessible(true);
            hudson.util.FormValidation result = (hudson.util.FormValidation) method.invoke(j.jenkins.getPluginManager());

            // Should return the WARNING, not OK
            assertThat("Should return WARNING even though later Downloadable returned OK",
                result.kind, is(hudson.util.FormValidation.Kind.WARNING));
            assertThat("Warning should be from AWarningDownloadable",
                result.getMessage().contains("Test WARNING"), is(true));

            // Verify both were called in the correct order
            assertThat("AWarningDownloadable should have been called", AWarningDownloadable.wasCalled, is(true));
            assertThat("OkDownloadable should have been called", OkDownloadable.wasCalled, is(true));
            assertThat("AWarningDownloadable should have been called before OkDownloadable",
                AWarningDownloadable.callOrder < OkDownloadable.callOrder, is(true));

        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            UpdateSite.neverUpdate = oldValueNeverUpdateSite;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
        }
    }

    /**
     * Tests that an ERROR from a later Downloadable takes precedence over
     * a WARNING from an earlier one. The method should continue processing and return an ERROR that reports both.
     */
    @Test
    void errorTakesPrecedenceOverWarning() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateSite = UpdateSite.neverUpdate;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;

        // Reset test downloadables
        AWarningDownloadable.reset();
        ErrorDownloadable.reset();

        try {
            DownloadService.signatureCheck = false;
            UpdateSite.neverUpdate = false;
            DownloadService.neverUpdate = false;

            // Set up one update site that returns OK
            Jenkins.get().getUpdateCenter().getSites().clear();
            UpdateSite us = new UpdateSite("test-site", Jenkins.get().getRootUrl() + "multiResultTest2/update-center.json");
            Jenkins.get().getUpdateCenter().getSites().add(us);
            assertThat(us.updateDirectly(false).get().kind, is(hudson.util.FormValidation.Kind.OK));

            // Call checkUpdatesServer - AWarningDownloadable returns WARNING, ErrorDownloadable returns ERROR
            java.lang.reflect.Method method = PluginManager.class.getDeclaredMethod("checkUpdatesServer");
            method.setAccessible(true);
            hudson.util.FormValidation result = (hudson.util.FormValidation) method.invoke(j.jenkins.getPluginManager());

            // Should return ERROR, not WARNING
            assertThat("Should return ERROR, not WARNING",
                result.kind, is(hudson.util.FormValidation.Kind.ERROR));
            assertThat("Error should be from ErrorDownloadable",
                result.getMessage().contains("Test ERROR"), is(true));
            assertThat("The warning should be reported too",
                result.getMessage().contains("Test WARNING"), is(true));

            // Verify both were called in the correct order - AWarningDownloadable first, then ErrorDownloadable
            assertThat("AWarningDownloadable should have been called", AWarningDownloadable.wasCalled, is(true));
            assertThat("ErrorDownloadable should have been called", ErrorDownloadable.wasCalled, is(true));
            assertThat("AWarningDownloadable should have been called before ErrorDownloadable",
                AWarningDownloadable.callOrder < ErrorDownloadable.callOrder, is(true));

        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            UpdateSite.neverUpdate = oldValueNeverUpdateSite;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
        }
    }

    @TestExtension("warningFromUpdateSiteDoesNotBlockToolMetadata")
    public static final class WarningUpdateCenterAction implements RootAction {

        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Update Site for warning test";
        }

        @Override
        public String getUrlName() {
            return "updateSiteWarningTest";
        }

        // The url has to end in update-center.json. See: UpdateSite#getMetadataUrlForDownloadable
        public void doDynamic(StaplerRequest2 staplerRequest, StaplerResponse2 staplerResponse) throws ServletException, IOException {
            staplerResponse.setContentType("text/json");
            staplerResponse.setStatus(200);
            staplerResponse.serveFile(staplerRequest,  UpdateSiteTest.extract("update-center.json"));
        }
    }

    /**
     * Test Downloadable that records when updateNow() is called.
     * This definitively proves that PluginManager.checkUpdatesServer() continues
     * past update site warnings to process tool metadata.
     */
    @TestExtension("warningFromUpdateSiteDoesNotBlockToolMetadata")
    public static class TestDownloadableRecorder extends DownloadService.Downloadable {
        static final java.util.concurrent.atomic.AtomicInteger CALL_COUNT = new java.util.concurrent.atomic.AtomicInteger(0);
        static volatile boolean wasCalled = false;

        @SuppressWarnings("RedundantModifier") // TestExtension requires public constructor
        public TestDownloadableRecorder() {
            super("test-downloadable-recorder");
        }

        @Override
        public hudson.util.FormValidation updateNow() throws IOException {
            CALL_COUNT.incrementAndGet();
            wasCalled = true;
            // Return OK immediately without calling super to avoid complex update site logic
            return hudson.util.FormValidation.ok();
        }

        static void reset() {
            CALL_COUNT.set(0);
            wasCalled = false;
        }
    }

    /**
     * Test Downloadable that always returns WARNING.
     * Used to test precedence logic.
     * Named with 'A' prefix to ensure it runs first when extensions are sorted by class name.
     */
    @TestExtension({"warningFromDownloadableSurvivesSubsequentSuccess", "errorTakesPrecedenceOverWarning"})
    public static class AWarningDownloadable extends DownloadService.Downloadable {
        static volatile boolean wasCalled = false;
        static volatile long callOrder = -1;
        static final java.util.concurrent.atomic.AtomicLong globalCallCounter = new java.util.concurrent.atomic.AtomicLong(0);

        @SuppressWarnings("RedundantModifier")
        public AWarningDownloadable() {
            super("warning-downloadable");
        }

        @Override
        public hudson.util.FormValidation updateNow() throws IOException {
            wasCalled = true;
            callOrder = globalCallCounter.getAndIncrement();
            return hudson.util.FormValidation.warning("Test WARNING from AWarningDownloadable");
        }

        static void reset() {
            wasCalled = false;
            callOrder = -1;
            globalCallCounter.set(0);
        }
    }

    /**
     * Test Downloadable that always returns OK.
     * Used to test that WARNING survives subsequent OK results.
     */
    @TestExtension("warningFromDownloadableSurvivesSubsequentSuccess")
    public static class OkDownloadable extends DownloadService.Downloadable {
        static volatile boolean wasCalled = false;
        static volatile long callOrder = -1;

        @SuppressWarnings("RedundantModifier")
        public OkDownloadable() {
            super("ok-downloadable");
        }

        @Override
        public hudson.util.FormValidation updateNow() throws IOException {
            wasCalled = true;
            callOrder = AWarningDownloadable.globalCallCounter.getAndIncrement();
            return hudson.util.FormValidation.ok();
        }

        static void reset() {
            wasCalled = false;
            callOrder = -1;
        }
    }

    /**
     * Test Downloadable that always returns ERROR.
     * Used to test that ERROR takes precedence over WARNING.
     */
    @TestExtension("errorTakesPrecedenceOverWarning")
    public static class ErrorDownloadable extends DownloadService.Downloadable {
        static volatile boolean wasCalled = false;
        static volatile long callOrder = -1;

        @SuppressWarnings("RedundantModifier")
        public ErrorDownloadable() {
            super("error-downloadable");
        }

        @Override
        public hudson.util.FormValidation updateNow() throws IOException {
            wasCalled = true;
            callOrder = AWarningDownloadable.globalCallCounter.getAndIncrement();
            return hudson.util.FormValidation.error("Test ERROR from ErrorDownloadable");
        }

        static void reset() {
            wasCalled = false;
            callOrder = -1;
        }
    }

    @TestExtension({"warningFromDownloadableSurvivesSubsequentSuccess", "errorTakesPrecedenceOverWarning"})
    public static final class MultiResultTestAction implements RootAction {
        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Multi-result test update site";
        }

        @Override
        public String getUrlName() {
            return "multiResultTest";
        }

        public void doDynamic(StaplerRequest2 request, StaplerResponse2 response) throws ServletException, IOException {
            response.setContentType("text/json");
            response.setStatus(200);
            response.serveFile(request, UpdateSiteTest.extract("update-center.json"));
        }
    }

    @TestExtension("errorTakesPrecedenceOverWarning")
    public static final class MultiResultTest2Action implements RootAction {
        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Multi-result test 2 update site";
        }

        @Override
        public String getUrlName() {
            return "multiResultTest2";
        }

        public void doDynamic(StaplerRequest2 request, StaplerResponse2 response) throws ServletException, IOException {
            response.setContentType("text/json");
            response.setStatus(200);
            response.serveFile(request, UpdateSiteTest.extract("update-center.json"));
        }
    }

    /**
     * Tests that when disableAllUpdates is true and checkUpdateAttempts > 1,
     * the policy warning is treated as a terminal, non-error result:
     * - No SEVERE logging occurs
     * - No retries happen (tool metadata updates still succeed)
     * - lastErrorCheckUpdateCenters contains the policy warning message (for user feedback)
     * - Page doesn't show "There were errors" wrapper (warning is shown directly)
     */
    @Test
    void policyWarningDoesNotTriggerRetriesOrErrorLogging() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateSite = UpdateSite.neverUpdate;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;
        int oldCheckUpdateAttempts = PluginManager.CHECK_UPDATE_ATTEMPTS;

        // Capture log messages
        logging.record(PluginManager.class, Level.INFO);
        logging.record(Retrier.class, Level.INFO).capture(50);

        try {
            // Disable signature check for test data
            DownloadService.signatureCheck = false;
            UpdateSite.neverUpdate = false;
            DownloadService.neverUpdate = false;

            // Set up a working update site
            Jenkins.get().getUpdateCenter().getSites().clear();
            UpdateSite us = new UpdateSite("test-site", Jenkins.get().getRootUrl() + "policyWarningTest/update-center.json");
            Jenkins.get().getUpdateCenter().getSites().add(us);

            // Seed the cache so updateDirectly works
            assertThat(us.updateDirectly(false).get().kind, is(hudson.util.FormValidation.Kind.OK));

            // Enable disableAllUpdates to make updateDirectlyNow return WARNING
            UpdateSite.disableAllUpdates = true;

            // Verify that UpdateSite.updateDirectlyNow() actually returns the policy warning
            // This confirms the test is checking the right scenario, not relying on cached data
            hudson.util.FormValidation directResult = us.updateDirectlyNow();
            assertThat("UpdateSite should return policy WARNING when disableAllUpdates=true",
                directResult.kind, is(hudson.util.FormValidation.Kind.WARNING));
            assertThat("UpdateSite should return the policy warning message",
                directResult.getMessage(), is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));

            // Enable retries to test they don't happen
            PluginManager.CHECK_UPDATE_ATTEMPTS = 3;

            // Click the check for updates button via the UI
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            HtmlPage p = wc.goTo("pluginManager");
            Page pageAfterClick = PluginManagerUtil.getCheckForUpdatesButton(p).click();
            String page = pageAfterClick.getWebResponse().getContentAsString();

            // Verify no error message wrapper is shown on the page
            // (policy warning is shown directly, not wrapped in "There were errors...")
            assertThat("Page should not show CheckUpdateServerError wrapper",
                page.contains(Messages.PluginManager_CheckUpdateServerError("")), is(false));

            // Verify the policy warning message is shown to the user
            assertThat("lastErrorCheckUpdateCenters should contain the policy warning message for user feedback",
                j.jenkins.getPluginManager().getLastErrorCheckUpdateCenters(), is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));

            // Verify no SEVERE logging occurred from PluginManager for the update check itself
            // Check actual LogRecord level and logger name, not message text
            assertThat("Should not log SEVERE from PluginManager for policy warning",
                logging.getRecords().stream().noneMatch(r ->
                    r.getLevel() == Level.SEVERE &&
                    r.getLoggerName().equals(PluginManager.class.getName())), is(true));

            // Verify no retry attempts were made (should succeed on first attempt)
            // Check Retrier logger for Attempt #2 or #3 messages
            assertThat("Should not have Attempt #2 (no retries)",
                logging.getRecords().stream().noneMatch(r ->
                    r.getLoggerName().equals(Retrier.class.getName()) &&
                    r.getMessage().contains("Attempt #2")), is(true));
            assertThat("Should not have Attempt #3 (no retries)",
                logging.getRecords().stream().noneMatch(r ->
                    r.getLoggerName().equals(Retrier.class.getName()) &&
                    r.getMessage().contains("Attempt #3")), is(true));

        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            UpdateSite.neverUpdate = oldValueNeverUpdateSite;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
            PluginManager.CHECK_UPDATE_ATTEMPTS = oldCheckUpdateAttempts;
        }
    }

    /**
     * Tests that the policy warning of several update sites is reported once, like the one of a single update site,
     * without retries or SEVERE logging.
     */
    @Test
    void policyWarningFromSeveralSitesDoesNotTriggerRetriesOrErrorLogging() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateSite = UpdateSite.neverUpdate;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;
        int oldCheckUpdateAttempts = PluginManager.CHECK_UPDATE_ATTEMPTS;

        logging.record(PluginManager.class, Level.INFO);
        logging.record(Retrier.class, Level.INFO).capture(50);

        try {
            DownloadService.signatureCheck = false;
            UpdateSite.neverUpdate = false;
            DownloadService.neverUpdate = false;

            Jenkins.get().getUpdateCenter().getSites().clear();
            for (String id : new String[] {"first-site", "second-site"}) {
                UpdateSite us = new UpdateSite(id, Jenkins.get().getRootUrl() + "policyWarningTest/update-center.json");
                Jenkins.get().getUpdateCenter().getSites().add(us);
                assertThat(us.updateDirectly(false).get().kind, is(FormValidation.Kind.OK));
            }

            UpdateSite.disableAllUpdates = true;
            PluginManager.CHECK_UPDATE_ATTEMPTS = 2;

            String error = j.jenkins.getPluginManager().checkUpdatesServerNow();

            assertThat(error, is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));
            assertThat(j.jenkins.getPluginManager().getLastErrorCheckUpdateCenters(), is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));
            assertThat("Should not log SEVERE from PluginManager for policy warnings",
                logging.getRecords().stream().noneMatch(r ->
                    r.getLevel() == Level.SEVERE &&
                    r.getLoggerName().equals(PluginManager.class.getName())), is(true));
            assertThat("Should not have Attempt #2 (no retries)",
                logging.getRecords().stream().noneMatch(r ->
                    r.getLoggerName().equals(Retrier.class.getName()) &&
                    r.getMessage().contains("Attempt #2")), is(true));
        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            UpdateSite.neverUpdate = oldValueNeverUpdateSite;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
            PluginManager.CHECK_UPDATE_ATTEMPTS = oldCheckUpdateAttempts;
        }
    }

    @TestExtension({"policyWarningDoesNotTriggerRetriesOrErrorLogging", "policyWarningFromSeveralSitesDoesNotTriggerRetriesOrErrorLogging"})
    public static final class PolicyWarningTestAction implements RootAction {
        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Policy warning test update site";
        }

        @Override
        public String getUrlName() {
            return "policyWarningTest";
        }

        public void doDynamic(StaplerRequest2 request, StaplerResponse2 response) throws ServletException, IOException {
            response.setContentType("text/json");
            response.setStatus(200);
            response.serveFile(request, UpdateSiteTest.extract("update-center.json"));
        }
    }

    /**
     * Tests that non-policy warnings from tool metadata are not masked by policy warnings.
     * When disableAllUpdates=true AND a Downloadable returns a non-policy warning,
     * the non-policy warning should take precedence and trigger retries/error logging.
     */
    @Test
    void nonPolicyWarningNotMaskedByPolicyWarning() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateSite = UpdateSite.neverUpdate;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;
        int oldCheckUpdateAttempts = PluginManager.CHECK_UPDATE_ATTEMPTS;

        // Reset test downloadable
        ToolMetadataWarningDownloadable.reset();

        // Capture log messages
        logging.record(PluginManager.class, Level.INFO);
        logging.record(Retrier.class, Level.INFO).capture(50);

        try {
            DownloadService.signatureCheck = false;
            UpdateSite.neverUpdate = false;
            DownloadService.neverUpdate = false;

            // Set up a working update site
            Jenkins.get().getUpdateCenter().getSites().clear();
            UpdateSite us = new UpdateSite("test-site", Jenkins.get().getRootUrl() + "policyWithToolWarningTest/update-center.json");
            Jenkins.get().getUpdateCenter().getSites().add(us);

            // Seed the cache
            assertThat(us.updateDirectly(false).get().kind, is(hudson.util.FormValidation.Kind.OK));

            // Enable disableAllUpdates to make UpdateSite return policy warning
            UpdateSite.disableAllUpdates = true;

            // Verify that UpdateSite.updateDirectlyNow() actually returns the policy warning
            hudson.util.FormValidation siteResult = us.updateDirectlyNow();
            assertThat("UpdateSite should return policy WARNING when disableAllUpdates=true",
                siteResult.kind, is(hudson.util.FormValidation.Kind.WARNING));
            assertThat("UpdateSite should return the policy warning message",
                siteResult.getMessage(), is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));

            // Enable retries to test they happen for non-policy warnings
            PluginManager.CHECK_UPDATE_ATTEMPTS = 3;

            // Click the check for updates button via the UI
            // - UpdateSite returns policy WARNING "disableAllUpdates..."
            // - ToolMetadataWarningDownloadable returns non-policy WARNING
            // - Non-policy warning should take precedence
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            HtmlPage p = wc.goTo("pluginManager");
            Page pageAfterClick = PluginManagerUtil.getCheckForUpdatesButton(p).click();
            String page = pageAfterClick.getWebResponse().getContentAsString();

            // Verify error message is shown on the page (non-policy warnings are failures)
            // The page should contain the error message text
            assertThat("Page should show error for non-policy warning",
                page.contains("tool installer metadata issue"), is(true));

            // Verify lastErrorCheckUpdateCenters is set
            assertThat("lastErrorCheckUpdateCenters should be set for non-policy warning",
                j.jenkins.getPluginManager().getLastErrorCheckUpdateCenters() != null, is(true));

            // Verify SEVERE logging occurred (non-policy warnings are treated as failures)
            assertThat("Should log SEVERE from PluginManager for non-policy warning",
                logging.getRecords().stream().anyMatch(r ->
                    r.getLevel() == Level.SEVERE &&
                    r.getLoggerName().equals(PluginManager.class.getName())), is(true));

            // Verify retries occurred
            assertThat("Should have retries for non-policy warning",
                logging.getRecords().stream().anyMatch(r ->
                    r.getLoggerName().equals(Retrier.class.getName()) &&
                    r.getMessage().contains("Attempt #2")), is(true));

        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            UpdateSite.neverUpdate = oldValueNeverUpdateSite;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
            PluginManager.CHECK_UPDATE_ATTEMPTS = oldCheckUpdateAttempts;
        }
    }

    /**
     * Test Downloadable that returns a non-policy WARNING to simulate tool metadata issues.
     */
    @TestExtension("nonPolicyWarningNotMaskedByPolicyWarning")
    public static class ToolMetadataWarningDownloadable extends DownloadService.Downloadable {
        static volatile boolean wasCalled = false;

        @SuppressWarnings("RedundantModifier")
        public ToolMetadataWarningDownloadable() {
            super("tool-metadata-warning-downloadable");
        }

        @Override
        public hudson.util.FormValidation updateNow() throws IOException {
            wasCalled = true;
            // Return a non-policy warning
            return hudson.util.FormValidation.warning("Test tool installer metadata issue");
        }

        static void reset() {
            wasCalled = false;
        }
    }

    @TestExtension("nonPolicyWarningNotMaskedByPolicyWarning")
    public static final class PolicyWithToolWarningTestAction implements RootAction {
        @Override
        public String getIconFileName() {
            return "gear2.png";
        }

        @Override
        public String getDisplayName() {
            return "Policy with tool warning test update site";
        }

        @Override
        public String getUrlName() {
            return "policyWithToolWarningTest";
        }

        public void doDynamic(StaplerRequest2 request, StaplerResponse2 response) throws ServletException, IOException {
            response.setContentType("text/json");
            response.setStatus(200);
            response.serveFile(request, UpdateSiteTest.extract("update-center.json"));
        }
    }

    /**
     * Tests that policy warnings are displayed to users via lastErrorCheckUpdateCenters.
     * This ensures users get feedback when clicking "refresh plugins" while updates are disabled.
     */
    @Test
    void policyWarningIsDisplayedToUser() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueDisableAllUpdates = UpdateSite.disableAllUpdates;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;

        try {
            // Disable signature check to avoid masking the policy warning with signature failures
            DownloadService.signatureCheck = false;
            DownloadService.neverUpdate = false;

            // Enable disableAllUpdates to generate a policy warning
            UpdateSite.disableAllUpdates = true;

            // Call checkUpdatesServer via reflection to bypass retry logic for simplicity
            java.lang.reflect.Method method = PluginManager.class.getDeclaredMethod("checkUpdatesServer");
            method.setAccessible(true);
            hudson.util.FormValidation result = (hudson.util.FormValidation) method.invoke(j.jenkins.getPluginManager());

            // Verify it returns the policy warning
            assertThat("Should return WARNING for policy",
                result.kind, is(hudson.util.FormValidation.Kind.WARNING));
            assertThat("Should return policy warning message",
                result.getMessage(), is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));

            // Now call the full doCheckUpdatesServer method to test the UI feedback path
            j.jenkins.getPluginManager().doCheckUpdatesServer();

            // Verify lastErrorCheckUpdateCenters contains the policy warning message
            assertThat("lastErrorCheckUpdateCenters should contain policy warning for user feedback",
                j.jenkins.getPluginManager().getLastErrorCheckUpdateCenters(),
                is(UpdateSite.DISABLE_ALL_UPDATES_WARNING));

        } finally {
            DownloadService.signatureCheck = oldValueSignatureCheck;
            UpdateSite.disableAllUpdates = oldValueDisableAllUpdates;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
        }
    }

    /**
     * Tests that non-policy warnings from update sites are properly captured and returned.
     * This covers warnings that are NOT the disableAllUpdates policy warning.
     */
    @Test
    void nonPolicyWarningFromUpdateSiteIsReturned() throws Exception {
        boolean oldValueSignatureCheck = DownloadService.signatureCheck;
        boolean oldValueNeverUpdateDownload = DownloadService.neverUpdate;

        // Save original update sites to restore later
        java.util.List<UpdateSite> originalSites = new java.util.ArrayList<>(
            Jenkins.get().getUpdateCenter().getSites()
        );

        try {
            // Disable signature check for test
            DownloadService.signatureCheck = false;
            DownloadService.neverUpdate = true; // Prevent tool metadata requests

            // Create a custom UpdateSite that returns a non-policy warning
            UpdateSite customSite = new UpdateSite("custom-warning-site", "http://example.com/update-center.json") {
                @Override
                public hudson.util.FormValidation updateDirectlyNow(boolean signatureCheck) {
                    return hudson.util.FormValidation.warning("Custom warning from update site");
                }
            };

            // Replace all sites with our custom site
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().add(customSite);

            // Call checkUpdatesServer via reflection
            java.lang.reflect.Method method = PluginManager.class.getDeclaredMethod("checkUpdatesServer");
            method.setAccessible(true);
            hudson.util.FormValidation result = (hudson.util.FormValidation) method.invoke(j.jenkins.getPluginManager());

            // Verify it returns the custom warning
            assertThat("Should return WARNING from update site",
                result.kind, is(hudson.util.FormValidation.Kind.WARNING));
            assertThat("Should return custom warning message (not policy warning)",
                result.getMessage(), is("Custom warning from update site"));
            assertNotEquals("Should NOT be the policy warning message",
                UpdateSite.DISABLE_ALL_UPDATES_WARNING, result.getMessage());

        } finally {
            // Restore all original state
            Jenkins.get().getUpdateCenter().getSites().clear();
            Jenkins.get().getUpdateCenter().getSites().addAll(originalSites);
            DownloadService.signatureCheck = oldValueSignatureCheck;
            DownloadService.neverUpdate = oldValueNeverUpdateDownload;
        }
    }

}

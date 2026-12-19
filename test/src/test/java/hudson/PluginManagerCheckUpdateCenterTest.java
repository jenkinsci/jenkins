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
import org.junit.jupiter.api.Timeout;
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
        checkUpdatesServerContinuesAfter(new CauseChainUpdateSite("OtherThreadUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json", false));
    }

    @Test
    @Issue("JENKINS-42896")
    @Timeout(60)
    void checkUpdatesServerHandlesCircularCauses() throws Exception {
        checkUpdatesServerContinuesAfter(new CauseChainUpdateSite("CircularCauseUpdateSite", Jenkins.get().getRootUrl() + "updateSiteRightJson/update-center.json", true));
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
     * An update site that fails with an {@link InterruptedException} of another thread deep in the cause chain,
     * or with a cause chain that loops back to itself.
     */
    private static final class CauseChainUpdateSite extends UpdateSite {
        private final boolean circular;

        CauseChainUpdateSite(String id, String url, boolean circular) {
            super(id, url);
            this.circular = circular;
        }

        @Override
        public FormValidation updateDirectlyNow() throws IOException {
            if (circular) {
                IOException first = new IOException("first");
                IOException second = new IOException("second", first);
                first.initCause(second);
                throw first;
            }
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

}

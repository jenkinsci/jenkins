package hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import hudson.model.DownloadService;
import hudson.model.RootAction;
import hudson.model.UpdateSite;
import hudson.model.UpdateSiteTest;
import hudson.util.HttpResponses;
import hudson.util.Retrier;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import org.htmlunit.Page;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
            // restore level
            pmLogger.setLevel(pmLevel);
            rLogger.setLevel(rLevel);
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

    @TestExtension("updateSiteReturn502Test")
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

    @TestExtension({"updateSiteWrongJsonTest", "changeLogLevelInLog"})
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

    @TestExtension("updateSiteRightJsonTest")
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
     * 1. No ERROR was encountered (which would cause immediate return)
     * 2. The method executed both loops (sites and downloadables) completely
     * 3. The first WARNING was preserved and returned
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
     * even when subsequent Downloadables return OK. This verifies the firstWarning logic.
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
     * a WARNING from an earlier one. The method should continue processing and return the ERROR.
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

    @TestExtension("policyWarningDoesNotTriggerRetriesOrErrorLogging")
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
     * This covers the branch at PluginManager.java:2207-2209 where firstWarning is set
     * for warnings that are NOT the disableAllUpdates policy warning.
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

            // Verify it returns the custom warning (proving the firstWarning branch was executed)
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

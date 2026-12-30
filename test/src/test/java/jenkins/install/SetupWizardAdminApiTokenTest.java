/*
 * The MIT License
 *
 * Copyright (c) 2026 Eunbin Son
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

package jenkins.install;

import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.User;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import jenkins.security.ApiTokenProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests the initial admin API token that {@link SetupWizard} reads from a file.
 */
@WithJenkins
class SetupWizardAdminApiTokenTest {

    private static final String TOKEN = "11" + "0123456789abcdef".repeat(2);

    @TempDir
    private Path tmp;

    private JenkinsRule j;

    private Field adminInitialApiToken;

    private Object originalValue;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        adminInitialApiToken = SetupWizard.class.getDeclaredField("ADMIN_INITIAL_API_TOKEN");
        adminInitialApiToken.setAccessible(true);
        originalValue = adminInitialApiToken.get(null);
    }

    @AfterEach
    void tearDown() throws Exception {
        adminInitialApiToken.set(null, originalValue);
    }

    @Test
    void createsTokenFromFileEndingWithNewline() throws Exception {
        assertTokenCreatedFromFile(TOKEN + System.lineSeparator());
    }

    @Test
    void createsTokenFromFileWithoutNewline() throws Exception {
        assertTokenCreatedFromFile(TOKEN);
    }

    private void assertTokenCreatedFromFile(String content) throws Exception {
        Path tokenFile = Files.writeString(tmp.resolve("token"), content);
        adminInitialApiToken.set(null, "@" + tokenFile);

        j.jenkins.setInstallState(InstallState.INITIAL_SECURITY_SETUP);

        User admin = User.getById(SetupWizard.initialSetupAdminUserName, false);
        assertTrue(admin.getProperty(ApiTokenProperty.class).matchesPassword(TOKEN));
    }
}

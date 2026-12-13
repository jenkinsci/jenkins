package hudson.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UpdateSiteWarningTest {

    private static final String VERSION_RANGE = ",\"versions\":[{\"name\":\"all\",\"pattern\":\".*\"}]";

    private String originalVersion;

    @BeforeEach
    void saveVersion() {
        originalVersion = Jenkins.VERSION;
    }

    @AfterEach
    void restoreVersion() {
        Jenkins.VERSION = originalVersion;
    }

    private static UpdateSite.Warning coreWarning(String versions) {
        UpdateSite site = new UpdateSite("default", "https://example.invalid/update-center.json");
        JSONObject o = JSONObject.fromObject("{\"type\":\"core\",\"id\":\"SECURITY-1\",\"name\":\"core\","
                + "\"message\":\"msg\",\"url\":\"https://example.invalid/\"" + versions + "}");
        return site.new Warning(o);
    }

    @Test
    void coreWarningWithVersionRangesIsNotRelevantWhenJenkinsVersionIsUnknown() {
        Jenkins.VERSION = null;
        assertFalse(coreWarning(VERSION_RANGE).isRelevant());
    }

    @Test
    void coreWarningWithoutVersionRangesIsNotRelevantWhenJenkinsVersionIsUnknown() {
        Jenkins.VERSION = null;
        assertFalse(coreWarning("").isRelevant());
    }

    @Test
    void coreWarningIsRelevantWhenJenkinsVersionIsKnownAndInRange() {
        Jenkins.VERSION = "2.500";
        assertTrue(coreWarning(VERSION_RANGE).isRelevant());
    }
}

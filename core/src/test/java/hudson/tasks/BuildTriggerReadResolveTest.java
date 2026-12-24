package hudson.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;

import hudson.model.Result;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;

public class BuildTriggerReadResolveTest {
    @Issue ("#28245")
    @Test
    void readResolveWithMissingChildProjects() {
        BuildTrigger trigger = (BuildTrigger) Jenkins.XSTREAM2.fromXML(
                "<hudson.tasks.BuildTrigger>"
                        + "<threshold><name>SUCCESS</name><ordinal>0</ordinal>"
                        + "<color>BLUE</color><completeBuild>true</completeBuild></threshold>"
                        + "</hudson.tasks.BuildTrigger>");

        assertEquals("", trigger.getChildProjectsValue());
        assertEquals(Result.SUCCESS, trigger.getThreshold());
    }
}

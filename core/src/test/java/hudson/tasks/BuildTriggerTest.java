package hudson.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import hudson.model.Result;
import hudson.util.XStream2;
import org.junit.jupiter.api.Test;

class BuildTriggerTest {

    @Test
    void readResolveCorrectsMissingChildProjects() {
        Object result = new XStream2().fromXML(
                "<hudson.tasks.BuildTrigger><threshold>SUCCESS</threshold></hudson.tasks.BuildTrigger>");
        BuildTrigger trigger = assertInstanceOf(BuildTrigger.class, result);
        assertEquals("", trigger.getChildProjectsValue());
        assertEquals(Result.SUCCESS, trigger.getThreshold());
    }

    @Test
    void readResolveKeepsChildProjects() {
        Object result = new XStream2().fromXML(
                "<hudson.tasks.BuildTrigger><childProjects>downstream</childProjects>"
                        + "<threshold>UNSTABLE</threshold></hudson.tasks.BuildTrigger>");
        BuildTrigger trigger = assertInstanceOf(BuildTrigger.class, result);
        assertEquals("downstream", trigger.getChildProjectsValue());
        assertEquals(Result.UNSTABLE, trigger.getThreshold());
    }
}

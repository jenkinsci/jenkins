package jenkins.util.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class FileBooleanTest {

    private static JenkinsRule j;

    @BeforeAll
    static void setUp(JenkinsRule rule) {
        // Don't need a separate Jenkins for each test.
        // Tests are independent, start faster if they all use a single Jenkins instance
        j = rule;
    }

    @Test
    void getFileName() {
        String path = j.jenkins.getRootDir().getAbsolutePath();
        final String foo = new FileBoolean(Jenkins.class, "foo").getAbsolutePath();
        final String fooPath = String.join(File.separator, path, Jenkins.class.getName(), "foo");
        assertEquals(fooPath, foo);
    }

    @Test
    void simpleOnOff() {
        FileBoolean simple = new FileBoolean(Jenkins.class, "simple");
        assertFalse(simple.get());
        assertFalse(simple.fastGet());
        assertFalse(simple.isOn());
        assertTrue(simple.isOff());

        simple.on();
        assertTrue(simple.isOn());
        assertFalse(simple.isOff());

        simple.off();
        assertFalse(simple.isOn());
        assertTrue(simple.isOff());

        simple.set(true);
        assertTrue(simple.isOn());
        assertFalse(simple.isOff());

        simple.set(false);
        assertFalse(simple.isOn());
        assertTrue(simple.isOff());
    }

    public static class StaticNestedClass {
    }

    @Test
    void getFileNameStaticNestedClass() {
        String path = j.jenkins.getRootDir().getAbsolutePath();
        final String fileName = "staticNested";
        final String staticNestedName = new FileBoolean(FileBooleanTest.StaticNestedClass.class, fileName).getAbsolutePath();
        final String staticNestedPath = String.join(File.separator, path, FileBooleanTest.StaticNestedClass.class.getName(), fileName);
        assertEquals(staticNestedName, staticNestedPath.replace('$', '.'));
    }

    @Test
    void staticNestedOnOff() {
        FileBoolean staticNested = new FileBoolean(FileBooleanTest.StaticNestedClass.class, "staticNested");
        assertFalse(staticNested.get());
        assertFalse(staticNested.fastGet());
        assertFalse(staticNested.isOn());
        assertTrue(staticNested.isOff());

        staticNested.on();
        assertTrue(staticNested.isOn());
        assertFalse(staticNested.isOff());

        staticNested.off();
        assertFalse(staticNested.isOn());
        assertTrue(staticNested.isOff());

        staticNested.set(true);
        assertTrue(staticNested.isOn());
        assertFalse(staticNested.isOff());

        staticNested.set(false);
        assertFalse(staticNested.isOn());
        assertTrue(staticNested.isOff());
    }

    private class InnerClass {
    }

    @Test
    void getFileNameInnerClass() {
        String path = j.jenkins.getRootDir().getAbsolutePath();
        final String fileName = "inner";
        final String innerName = new FileBoolean(FileBooleanTest.InnerClass.class, fileName).getAbsolutePath();
        final String innerPath = String.join(File.separator, path, FileBooleanTest.InnerClass.class.getName(), fileName);
        assertEquals(innerName, innerPath.replace('$', '.'));
    }

    @Test
    void innerOnOff() {
        FileBoolean inner = new FileBoolean(FileBooleanTest.StaticNestedClass.class, "inner");
        assertFalse(inner.get());
        assertFalse(inner.fastGet());
        assertFalse(inner.isOn());
        assertTrue(inner.isOff());

        inner.on();
        assertTrue(inner.isOn());
        assertFalse(inner.isOff());

        inner.off();
        assertFalse(inner.isOn());
        assertTrue(inner.isOff());

        inner.set(true);
        assertTrue(inner.isOn());
        assertFalse(inner.isOff());

        inner.set(false);
        assertFalse(inner.isOn());
        assertTrue(inner.isOff());
    }
}

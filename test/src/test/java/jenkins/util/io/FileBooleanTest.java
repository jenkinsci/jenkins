package jenkins.util.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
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
        testMethods(simple);
    }

    private void testMethods(FileBoolean fileBoolean) {
        assertFalse(fileBoolean.fastGet());
        assertFalse(fileBoolean.get());
        assertFalse(fileBoolean.isOn());
        assertTrue(fileBoolean.isOff());

        fileBoolean.on();
        assertTrue(fileBoolean.isOn());
        assertFalse(fileBoolean.isOff());
        assertTrue(fileBoolean.fastGet());
        assertTrue(fileBoolean.get());

        fileBoolean.off();
        assertFalse(fileBoolean.isOn());
        assertTrue(fileBoolean.isOff());
        assertFalse(fileBoolean.fastGet());
        assertFalse(fileBoolean.get());

        fileBoolean.set(true);
        assertTrue(fileBoolean.isOn());
        assertFalse(fileBoolean.isOff());
        assertTrue(fileBoolean.get());
        assertTrue(fileBoolean.fastGet());

        fileBoolean.set(false);
        assertFalse(fileBoolean.isOn());
        assertTrue(fileBoolean.isOff());
        assertFalse(fileBoolean.get());
        assertFalse(fileBoolean.fastGet());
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
        testMethods(staticNested);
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
        testMethods(inner);
    }

    @Test
    void rootPathAsName() {
        // Invalid to use root directory
        FileBoolean root = new FileBoolean(new File(File.separator));
        assertTrue(root.fastGet());
        assertTrue(root.get());
        assertTrue(root.isOn());
        assertFalse(root.isOff());

        // Confirm that the off() method ignores the failure to toggle the boolean
        root.off();
        assertTrue(root.fastGet());
        assertTrue(root.get());
        assertTrue(root.isOn());
        assertFalse(root.isOff());
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "/x/y/z can be created on Windows")
    void exceptionOnInvalidPath() {
        // Invalid to use path that does not have write permission
        FileBoolean willThrow = new FileBoolean(new File("/x/y/z"));
        assertFalse(willThrow.fastGet());
        assertFalse(willThrow.get());
        assertFalse(willThrow.isOn());
        assertTrue(willThrow.isOff());

        // Confirm that the on() method ignores the failure to toggle the boolean
        willThrow.on();
        assertFalse(willThrow.fastGet());
        assertFalse(willThrow.get());
        assertFalse(willThrow.isOn());
        assertTrue(willThrow.isOff());
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "/bin/ is not an existing Windows directory")
    void exceptionOffInvalidPath() {
        // Invalid to use directory that cannot be deleted as File argument
        FileBoolean willThrow = new FileBoolean(new File("/bin/"));
        assertTrue(willThrow.fastGet());
        assertTrue(willThrow.get());
        assertTrue(willThrow.isOn());
        assertFalse(willThrow.isOff());

        // Confirm that the off() method ignores failure to delete the File
        willThrow.off();
        assertTrue(willThrow.fastGet());
        assertTrue(willThrow.get());
        assertTrue(willThrow.isOn());
        assertFalse(willThrow.isOff());
    }
}

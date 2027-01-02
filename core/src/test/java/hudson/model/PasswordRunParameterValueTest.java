package hudson.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

class PasswordRunParameterValueTest {

    @Test
    void comparePasswordParameterValue() {
        PasswordParameterValue ppv = new PasswordParameterValue("ppv", "secret1");
        PasswordParameterValue ppvSame = new PasswordParameterValue("ppv", "secret1");
        PasswordParameterValue ppvOtherValue = new PasswordParameterValue("ppv", "secret2");
        PasswordParameterValue ppvOtherName = new PasswordParameterValue("other", "secret1");

        assertEquals(ppv, ppvSame);
        assertEquals(ppv.hashCode(), ppvSame.hashCode());
        assertNotEquals(ppv, ppvOtherValue);
        assertNotEquals(ppv, ppvOtherName);
        assertEquals(ppv, ppv);
        assertNotEquals(ppv, null);
        assertNotEquals(ppv, new StringParameterValue("ppv", "secret1"));
    }

    @Test
    void compareRunParameterValue() throws Exception {
        Field escapeHatch = RunParameterValue.class.getDeclaredField("SKIP_EXISTENCE_CHECK");
        escapeHatch.setAccessible(true);
        boolean original = escapeHatch.getBoolean(null);
        escapeHatch.set(null, true);
        try {
            RunParameterValue rpv = new RunParameterValue("rpv", "job#1");
            RunParameterValue rpvSame = new RunParameterValue("rpv", "job#1");
            RunParameterValue rpvOtherValue = new RunParameterValue("rpv", "job#2");
            RunParameterValue rpvOtherName = new RunParameterValue("other", "job#1");

            assertEquals(rpv, rpvSame);
            assertEquals(rpv.hashCode(), rpvSame.hashCode());
            assertNotEquals(rpv, rpvOtherValue);
            assertNotEquals(rpv, rpvOtherName);
            assertEquals(rpv, rpv);
            assertNotEquals(rpv, null);
            assertNotEquals(rpv, new StringParameterValue("rpv", "job#1"));
        } finally {
            escapeHatch.set(null, original);
        }
    }
}

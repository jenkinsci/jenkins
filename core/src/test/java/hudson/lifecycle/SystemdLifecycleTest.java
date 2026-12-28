package hudson.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class SystemdLifecycleTest {

    @Test
    void extendTimeoutMessageUsesAsciiDigits() {
        Locale defaultLocale = Locale.getDefault();
        try {
            for (String tag : new String[] {"en-US", "ar-EG", "fa-IR", "hi-IN-u-nu-deva"}) {
                Locale.setDefault(Locale.forLanguageTag(tag));
                assertEquals(
                        "EXTEND_TIMEOUT_USEC=15000000",
                        SystemdLifecycle.extendTimeoutMessage(15, TimeUnit.SECONDS),
                        "default locale " + tag);
            }
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }
}

package hudson.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BootFailureLoadAttemptsTest {

    @TempDir
    private File home;

    @Test
    void attemptsAreParsedRegardlessOfDefaultLocale() throws Exception {
        // WebAppMain.recordBootAttempt writes Date.toString(), which is always in English.
        Date first = new Date(1_700_000_000_000L);
        Date second = new Date(1_700_000_060_000L);
        String lines = first + "\n" + second + "\n";
        Files.writeString(BootFailure.getBootFailureFile(home).toPath(), lines, Charset.defaultCharset());

        Locale previous = Locale.getDefault();
        try {
            for (Locale locale : List.of(Locale.US, Locale.GERMANY, Locale.FRANCE, Locale.forLanguageTag("th-TH"))) {
                Locale.setDefault(locale);
                List<Date> attempts = new BootFailure() { }.loadAttempts(home);
                assertEquals(List.of(first, second), attempts, "default locale " + locale);
            }
        } finally {
            Locale.setDefault(previous);
        }
    }
}

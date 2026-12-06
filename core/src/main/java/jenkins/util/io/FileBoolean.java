package jenkins.util.io;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.Util;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;

/**
 * Uses a presence/absence of a file as a persisted boolean storage.
 *
 * <p>
 * This is convenient when you need to store just a few bits of infrequently accessed information
 * as you can forget the explicit persistence of it. This class masks I/O problem, so if the persistence
 * fails, you'll get no error report.
 *
 * @author Kohsuke Kawaguchi
 * @since 1.498
 */
public class FileBoolean {
    private final File file;
    private volatile Boolean state;

    public FileBoolean(@NonNull File file) {
        this.file = file;
    }

    @SuppressFBWarnings(value = {"NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE", "PATH_TRAVERSAL_IN"},
                        justification = "API used by very few plugins, low risk.")
    public FileBoolean(@NonNull Class owner, @NonNull String name) {
        this(new File(Jenkins.get().getRootDir(),
                      Path.of(owner.getName().replace('$', '.'),
                              Path.of(name).getFileName().toString()).toString()));
    }

    /**
     * Gets the current state. True if the file exists, false if it doesn't.
     */
    public boolean get() {
        return state = file.exists();
    }

    /**
     * @return the getFilePath or empty string
     */
    public String getFilePath() {
        if (file == null) return "";
        return file.getAbsolutePath();
    }

    /**
     * Like {@link #get()} except instead of checking the actual file, use the result from the last {@link #get()} call.
     */
    public boolean fastGet() {
        if (state == null)    return get();
        return state;
    }

    public boolean isOn() { return get(); }

    public boolean isOff() { return !get(); }

    public void set(boolean b) {
        if (b) {
            on();
        } else {
            off();
        }
    }

    public void on() {
        try {
            Util.createDirectories(file.getParentFile().toPath());
            Files.newOutputStream(file.toPath()).close();
            get();  // update state
        } catch (IOException | InvalidPathException e) {
            LOGGER.log(Level.WARNING, "Failed to touch " + file);
        }
    }

    public void off() {
        try {
            Files.deleteIfExists(file.toPath());
            get();  // update state
        } catch (IOException | InvalidPathException e) {
            LOGGER.log(Level.WARNING, "Failed to delete " + file);
        }
    }

    private static final Logger LOGGER = Logger.getLogger(FileBoolean.class.getName());
}

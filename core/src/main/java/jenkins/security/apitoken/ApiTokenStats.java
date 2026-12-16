/*
 * The MIT License
 *
 * Copyright (c) 2018, CloudBees, Inc.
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

package jenkins.security.apitoken;

import com.google.common.annotations.VisibleForTesting;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.BulkChange;
import hudson.Util;
import hudson.XmlFile;
import hudson.init.Terminator;
import hudson.model.Saveable;
import hudson.model.User;
import hudson.model.listeners.SaveableListener;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.util.SystemProperties;
import jenkins.util.Timer;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

@Restricted(NoExternalUse.class)
public class ApiTokenStats implements Saveable {
    private static final Logger LOGGER = Logger.getLogger(ApiTokenStats.class.getName());

    /**
     * How long a token use may wait before it is written to disk, so that a client calling the API many times
     * a second causes one write rather than one per request. With zero or less, each use is written as it happens.
     */
    static /* non-final for Groovy */ int SAVE_DELAY_SECONDS =
            SystemProperties.getInteger(ApiTokenStats.class.getName() + ".saveDelaySeconds", 10);

    /**
     * Statistics with token uses not written to disk yet, written when Jenkins stops.
     * Statistics stay here until their uses are written, so that stopping Jenkins waits for a write in progress,
     * and tries again after a write that failed.
     */
    private static final Set<ApiTokenStats> PENDING_SAVES = ConcurrentHashMap.newKeySet();

    /**
     * The Jenkins instance that is stopping, once {@link #savePendingUsesOfAll} has run. Its timer may not run
     * scheduled writes, so uses from then on are written as they happen.
     */
    private static volatile WeakReference<Jenkins> stopping = new WeakReference<>(null);

    /**
     * Normally a user will not have more 2-3 tokens at a time,
     * so there is no need to store a map here
     */
    private List<SingleTokenStats> tokenStats;

    private transient User user;

    /**
     * The scheduled write of token uses that are not on disk yet, if any.
     */
    private transient ScheduledFuture<?> scheduledSave;

    /**
     * Counts scheduled writes, so that a write scheduled earlier and replaced by {@link #save} does nothing
     * if it runs anyway.
     */
    @VisibleForTesting
    transient int saveGeneration;

    @VisibleForTesting
    transient File parent;

    @VisibleForTesting
    ApiTokenStats() {
        this.init();
    }

    private Object readResolve() {
        this.init();
        return this;
    }

    private void init() {
        if (this.tokenStats == null) {
            this.tokenStats = new ArrayList<>();
        } else {
            keepLastUpdatedUnique();
        }
    }

    /**
     * In case of duplicate entries, we keep only the last updated element
     */
    private void keepLastUpdatedUnique() {
        Map<String, SingleTokenStats> temp = new HashMap<>();
        this.tokenStats.forEach(candidate -> {
            SingleTokenStats current = temp.get(candidate.tokenUuid);
            if (current == null) {
                temp.put(candidate.tokenUuid, candidate);
            } else {
                int comparison = SingleTokenStats.COMP_BY_LAST_USE_THEN_COUNTER.compare(current, candidate);
                if (comparison < 0) {
                    // candidate was updated more recently (or has a bigger counter in case of perfectly equivalent dates)
                    temp.put(candidate.tokenUuid, candidate);
                }
            }
        });

        this.tokenStats = new ArrayList<>(temp.values());
    }

    /**
     * @deprecated use {@link #load(User)} instead of {@link #load(File)}
     * The method will be removed in a later version as it's an internal one
     */
    @Deprecated
    // to force even if someone wants to remove the one from the class
    @Restricted(NoExternalUse.class)
    void setParent(@NonNull File parent) {
        this.parent = parent;
    }

    private boolean areStatsDisabled() {
        return !ApiTokenPropertyConfiguration.get().isUsageStatisticsEnabled();
    }

    /**
     * Will trigger the save if there is some modifications
     */
    public synchronized void removeId(@NonNull String tokenUuid) {
        if (areStatsDisabled()) {
            return;
        }

        boolean tokenRemoved = tokenStats.removeIf(s -> s.tokenUuid.equals(tokenUuid));
        if (tokenRemoved) {
            save();
        }
    }

    /**
     * Will trigger the save if there is some modifications
     */
    public synchronized void removeAll() {
        int size = tokenStats.size();
        tokenStats.clear();
        if (size > 0) {
            save();
        }
    }

    public synchronized void removeAllExcept(@NonNull String tokenUuid) {
        int sizeBefore = tokenStats.size();
        tokenStats.removeIf(s -> !s.tokenUuid.equals(tokenUuid));
        int sizeAfter = tokenStats.size();
        if (sizeBefore != sizeAfter) {
            save();
        }
    }

   /**
     * Will trigger the save
     */
    public @NonNull SingleTokenStats updateUsageForId(@NonNull String tokenUuid) {
        if (areStatsDisabled()) {
            return new SingleTokenStats(tokenUuid);
        }

        return updateUsageForIdIfNeeded(tokenUuid);
    }


    @SuppressFBWarnings(value = "IS2_INCONSISTENT_SYNC", justification = "access is in fact synchronized")
    private synchronized SingleTokenStats updateUsageForIdIfNeeded(@NonNull String tokenUuid) {
        SingleTokenStats stats = findById(tokenUuid)
                .orElseGet(() -> {
                    SingleTokenStats result = new SingleTokenStats(tokenUuid);
                    tokenStats.add(result);
                    return result;
                });

        stats.notifyUse();
        scheduleSave();

        return stats;
    }

    /**
     * Writes the statistics after {@link #SAVE_DELAY_SECONDS}, unless a write is already scheduled.
     */
    private synchronized void scheduleSave() {
        if (SAVE_DELAY_SECONDS <= 0 || isStopping()) {
            save();
            return;
        }
        PENDING_SAVES.add(this);
        if (scheduledSave == null) {
            int generation = ++saveGeneration;
            scheduledSave = Timer.get().schedule(() -> savePendingUses(generation), SAVE_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    @VisibleForTesting
    synchronized void savePendingUses(int generation) {
        if (generation == saveGeneration) {
            savePendingUses();
        }
    }

    /**
     * Writes token uses that are not on disk yet. Does nothing if the user folder has gone, such as when
     * the user was deleted after using a token, so that the folder is not created again.
     * If the write fails, it is tried again later.
     */
    @VisibleForTesting
    synchronized void savePendingUses() {
        if (!PENDING_SAVES.contains(this)) {
            return;
        }
        cancelScheduledSave();
        File userFolder = getUserFolder();
        if (userFolder == null || !userFolder.isDirectory()) {
            PENDING_SAVES.remove(this);
            return;
        }
        if (write()) {
            PENDING_SAVES.remove(this);
        } else if (!isStopping()) {
            scheduleSave();
        }
    }

    /**
     * Drops token uses that are not on disk yet, waiting for a write in progress, as when the user is deleted.
     */
    public synchronized void discardPendingUses() {
        cancelScheduledSave();
        PENDING_SAVES.remove(this);
    }

    private void cancelScheduledSave() {
        if (scheduledSave != null) {
            scheduledSave.cancel(false);
            scheduledSave = null;
            saveGeneration++;
        }
    }

    /**
     * Writes the token uses that are not on disk yet of the statistics stored in a user folder,
     * before the statistics are loaded from it again.
     */
    private static void savePendingUsesIn(@NonNull File userFolder) {
        for (ApiTokenStats stats : PENDING_SAVES) {
            if (Objects.equals(stats.getUserFolder(), userFolder)) {
                stats.savePendingUses();
            }
        }
    }

    /**
     * Writes the token uses of all users that are not on disk yet, and the uses that follow as they happen.
     */
    @Terminator
    public static void savePendingUsesOfAll() {
        stopping = new WeakReference<>(Jenkins.getInstanceOrNull());
        for (ApiTokenStats stats : PENDING_SAVES) {
            stats.savePendingUses();
        }
    }

    private static boolean isStopping() {
        Jenkins jenkins = Jenkins.getInstanceOrNull();
        return jenkins != null && stopping.get() == jenkins;
    }

    public synchronized @NonNull SingleTokenStats findTokenStatsById(@NonNull String tokenUuid) {
        if (areStatsDisabled()) {
            return new SingleTokenStats(tokenUuid);
        }

        // if we create a new empty stats object, no need to add it to the list
        return findById(tokenUuid)
                .orElse(new SingleTokenStats(tokenUuid));
    }

    private @NonNull Optional<SingleTokenStats> findById(@NonNull String tokenUuid) {
        return tokenStats.stream()
                .filter(s -> s.tokenUuid.equals(tokenUuid))
                .findFirst();
    }

    /**
     * Saves the configuration info to the disk.
     */
    @Override
    public synchronized void save() {
        cancelScheduledSave();
        PENDING_SAVES.remove(this);
        write();
    }

    /**
     * Writes the statistics to disk.
     *
     * @return {@code false} if the write failed
     */
    private synchronized boolean write() {
        if (areStatsDisabled()) {
            return true;
        }

        if (BulkChange.contains(this))
            return true;

        /*
         * Note: the userFolder should never be null at this point.
         * The userFolder could be null during User creation with the new storage approach
         * but when this code is called, from token used / removed, the folder exists.
         */
        File userFolder = getUserFolder();
        if (userFolder == null) {
            return true;
        }

        XmlFile configFile = getConfigFile(userFolder);
        try {
            configFile.write(this);
            SaveableListener.fireOnChange(this, configFile);
            return true;
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to save " + configFile, e);
            return false;
        }
    }

    private @CheckForNull File getUserFolder() {
        File userFolder = parent;
        if (userFolder == null && this.user != null) {
            userFolder = user.getUserFolder();
            if (userFolder == null) {
                LOGGER.log(Level.INFO, "No user folder yet for user {0}", user.getId());
                return null;
            }
            this.parent = userFolder;
        }

        return userFolder;
    }

    /**
     * Loads the data from the disk into the new object.
     * <p>
     * If the file is not present, a fresh new instance is created.
     *
     * @deprecated use {@link #load(User)} instead
     * The method will be removed in a later version as it's an internal one
     */
    @Deprecated
    // to force even if someone wants to remove the one from the class
    @Restricted(NoExternalUse.class)
    public static @NonNull ApiTokenStats load(@CheckForNull File parent) {
        // even if we are not using statistics, we load the existing one in case the configuration
        // is enabled afterwards to avoid erasing data

        if (parent == null) {
            return new ApiTokenStats();
        }

        ApiTokenStats apiTokenStats = internalLoad(parent);
        if (apiTokenStats == null) {
            apiTokenStats = new ApiTokenStats();
        }

        apiTokenStats.setParent(parent);
        return apiTokenStats;
    }

    /**
     * Loads the data from the user folder into the new object.
     * <p>
     * If the folder does not exist yet, a fresh new instance is created.
     */
    public static @NonNull ApiTokenStats load(@NonNull User user) {
        // even if we are not using statistics, we load the existing one in case the configuration
        // is enabled afterwards to avoid erasing data

        ApiTokenStats apiTokenStats = null;

        File userFolder = user.getUserFolder();
        if (userFolder != null) {
            apiTokenStats = internalLoad(userFolder);
        }

        if (apiTokenStats == null) {
            apiTokenStats = new ApiTokenStats();
        }

        apiTokenStats.user = user;

        return apiTokenStats;
    }

    @VisibleForTesting
    static @CheckForNull ApiTokenStats internalLoad(@NonNull File userFolder) {
        // as when users are reloaded, the uses held by the statistics being replaced must be on disk first
        savePendingUsesIn(userFolder);
        ApiTokenStats apiTokenStats = null;
        XmlFile statsFile = getConfigFile(userFolder);
        if (statsFile.exists()) {
            try {
                apiTokenStats = (ApiTokenStats) statsFile.unmarshal(ApiTokenStats.class);
                apiTokenStats.parent = userFolder;
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Failed to load " + statsFile, e);
            }
        }

        return apiTokenStats;
    }

    protected static @NonNull XmlFile getConfigFile(@NonNull File parent) {
        return new XmlFile(new File(parent, "apiTokenStats.xml"));
    }

    public static class SingleTokenStats {
        private static Comparator<SingleTokenStats> COMP_BY_LAST_USE_THEN_COUNTER =
                Comparator.comparing(SingleTokenStats::getLastUseDate, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(SingleTokenStats::getUseCounter);

        private final String tokenUuid;
        private Date lastUseDate;
        private Integer useCounter;

        private SingleTokenStats(String tokenUuid) {
            this.tokenUuid = tokenUuid;
        }

        private Object readResolve() {
            if (this.useCounter != null) {
                // to avoid negative numbers to be injected
                this.useCounter = Math.max(0, this.useCounter);
            }
            return this;
        }

        private void notifyUse() {
            this.useCounter = useCounter == null ? 1 : useCounter + 1;
            this.lastUseDate = new Date();
        }

        public String getTokenUuid() {
            return tokenUuid;
        }

        // used by Jelly view
        public int getUseCounter() {
            return useCounter == null ? 0 : useCounter;
        }

        // used by Jelly view
        public Date getLastUseDate() {
            return lastUseDate;
        }

        // used by Jelly view
        /**
         * Return the number of days since the last usage
         * Relevant only if the lastUseDate is not null
         */
        public long getNumDaysUse() {
            return lastUseDate == null ? 0 : Util.daysElapsedSince(lastUseDate);
        }
    }
}

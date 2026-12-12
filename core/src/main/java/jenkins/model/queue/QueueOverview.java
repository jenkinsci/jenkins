/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package jenkins.model.queue;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.Action;
import hudson.model.Computer;
import hudson.model.ComputerSet;
import hudson.model.Item;
import hudson.model.Label;
import hudson.model.ModelObject;
import hudson.model.Queue;
import hudson.model.Run;
import hudson.model.labels.LabelAtom;
import hudson.model.queue.CauseOfBlockage;
import hudson.model.queue.SubTask;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.security.AccessControlled;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.IComputer;
import jenkins.model.IDisplayExecutor;
import jenkins.model.IExecutor;
import jenkins.model.Jenkins;
import jenkins.util.SystemProperties;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * A page under {@link ComputerSet} that shows the build queue and what every executor is doing, as cards that
 * can be searched and filtered.
 *
 * <p>The page loads its content from {@link #doData}. The queue and executor state is read at most once per
 * {@link #REFRESH_MILLIS} (per locale, as the reasons an item waits are localized) and shared by every viewer,
 * so the cost on the controller doesn't grow with the number of people looking at the page. What a viewer may
 * see is filtered from that shared state for each request, which is cheap. The response carries an ETag, and
 * as the times in it are absolute, it only changes when the queue or an executor does.
 */
@Restricted(NoExternalUse.class)
public class QueueOverview implements ModelObject {

    private static final Logger LOGGER = Logger.getLogger(QueueOverview.class.getName());

    /**
     * How long, in milliseconds, the state read from the queue and executors is shared before it is read again.
     */
    static /* non-final for script console */ long REFRESH_MILLIS =
            SystemProperties.getLong(QueueOverview.class.getName() + ".refreshMillis", 1000L);

    /**
     * The most queue items sent to the page, after the search is applied.
     */
    static /* non-final for script console */ int MAX_QUEUE_ITEMS =
            SystemProperties.getInteger(QueueOverview.class.getName() + ".maxQueueItems", 1000);

    private static final Map<Locale, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();

    /** Reads older than this aren't kept, as no page is polling them. */
    private static final long STALE_MILLIS = 60_000;

    /** At most this many locales are kept at once. */
    static final int MAX_LOCALES = 16;

    private final ComputerSet owner;

    public QueueOverview(@NonNull ComputerSet owner) {
        this.owner = owner;
    }

    public ComputerSet getOwner() {
        return owner;
    }

    @Override
    public String getDisplayName() {
        return Messages.QueueOverview_DisplayName();
    }

    public String getDescription() {
        return Messages.QueueOverview_Description();
    }

    /**
     * Links to the page, for menus such as the overflow menu of the dashboard. Its URL is relative to the root URL.
     */
    @Restricted(NoExternalUse.class)
    public static final class LinkAction implements Action {
        @Override
        public String getIconFileName() {
            return "symbol-hourglass";
        }

        @Override
        public String getDisplayName() {
            return Messages.QueueOverview_DisplayName();
        }

        @Override
        public String getUrlName() {
            return "computer/queue/";
        }
    }

    /**
     * The queue and executors as JSON, for the page to render.
     *
     * <p>The {@code q} parameter limits the queue items and agents to those matching all its words.
     */
    public void doData(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
        Jenkins.get().checkPermission(Jenkins.READ);
        Snapshot snapshot = snapshot(req.getLocale(), System.currentTimeMillis());
        JSONObject json = render(snapshot, Search.of(req.getParameter("q"), req.getParameter("queue")));
        // The time the state was read changes every time it is read, so it isn't part of the ETag
        String etag = '"' + digest(json.toString().getBytes(StandardCharsets.UTF_8)) + '"';
        json.put("timestamp", snapshot.timestamp);
        rsp.setHeader("Cache-Control", "no-cache, private");
        rsp.setHeader("ETag", etag);
        if (etag.equals(req.getHeader("If-None-Match"))) {
            rsp.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
            return;
        }
        rsp.setContentType("application/json;charset=UTF-8");
        try (OutputStream out = rsp.getCompressedOutputStream(req)) {
            out.write(json.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Reading the state of the queue and executors, shared by all viewers

    static Snapshot snapshot(Locale locale, long now) {
        Snapshot current = SNAPSHOTS.get(locale);
        if (current != null && now - current.timestamp < REFRESH_MILLIS) {
            return current;
        }
        // Concurrent viewers wait for one read rather than each reading the queue themselves
        synchronized (SNAPSHOTS) {
            current = SNAPSHOTS.get(locale);
            if (current != null && System.currentTimeMillis() - current.timestamp < REFRESH_MILLIS) {
                return current;
            }
            Snapshot fresh;
            try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
                fresh = Snapshot.read();
            }
            // The locale comes from the request, so drop reads nobody is polling rather than keep one per locale ever asked for
            SNAPSHOTS.values().removeIf(old -> fresh.timestamp - old.timestamp > STALE_MILLIS);
            if (SNAPSHOTS.size() >= MAX_LOCALES) {
                SNAPSHOTS.clear();
            }
            SNAPSHOTS.put(locale, fresh);
            return fresh;
        }
    }

    /** Forgets the shared state, so that the next request reads it again. */
    static int cachedLocales() {
        return SNAPSHOTS.size();
    }

    static void reset() {
        SNAPSHOTS.clear();
    }

    record QueueEntry(
            Queue.Item item,
            String name,
            String url,
            String state,
            @CheckForNull String why,
            long quietUntil,
            long since,
            boolean stuck,
            @CheckForNull String label,
            @CheckForNull String causes,
            String searchText) {}

    record ExecutorEntry(
            IExecutor executor,
            String displayName,
            @CheckForNull Queue.Executable executable,
            @CheckForNull ITask task,
            String url,
            long startedAt,
            long estimatedDuration,
            boolean likelyStuck,
            boolean pending,
            String searchText) {}

    record AgentEntry(
            IComputer computer,
            String name,
            String displayName,
            String url,
            String icon,
            String state,
            boolean connected,
            @CheckForNull String offlineReason,
            List<String> labels,
            int executors,
            int busy,
            List<ExecutorEntry> busyExecutors,
            String searchText) {}

    record LabelEntry(String name, int queued, int stuck, int total, int busy, int idle, int online, int nodes) {}

    record Snapshot(
            long timestamp,
            boolean quietingDown,
            List<QueueEntry> queue,
            List<AgentEntry> agents,
            List<LabelEntry> labels) {

        static Snapshot read() {
            long now = System.currentTimeMillis();
            Jenkins j = Jenkins.get();
            List<QueueEntry> queue = new ArrayList<>();
            Map<String, int[]> queuedByLabel = new LinkedHashMap<>();
            Map<String, Label> labelsByName = new LinkedHashMap<>();
            Queue.Item[] items = j.getQueue().getItems();
            // The queue lists the items most likely to be built soon last
            for (int i = items.length - 1; i >= 0; i--) {
                Queue.Item item = items[i];
                try {
                    QueueEntry entry = queueEntry(item, now);
                    queue.add(entry);
                    Label label = item.getAssignedLabel();
                    if (label != null) {
                        labelsByName.putIfAbsent(label.getName(), label);
                        int[] counts = queuedByLabel.computeIfAbsent(label.getName(), k -> new int[2]);
                        counts[0]++;
                        if (entry.stuck) {
                            counts[1]++;
                        }
                    }
                } catch (RuntimeException e) {
                    LOGGER.log(Level.FINE, e, () -> "Failed to read queue item " + item);
                }
            }

            List<AgentEntry> agents = new ArrayList<>();
            for (IComputer c : new ComputerSet().getComputers()) {
                try {
                    agents.add(agentEntry(c, now));
                } catch (RuntimeException e) {
                    LOGGER.log(Level.FINE, e, () -> "Failed to read computer " + c.getName());
                }
            }

            List<LabelEntry> labels = new ArrayList<>();
            for (Map.Entry<String, int[]> e : queuedByLabel.entrySet()) {
                Label label = labelsByName.get(e.getKey());
                int total = label.getTotalExecutors();
                int busy = label.getBusyExecutors();
                int online = 0;
                for (var node : label.getNodes()) {
                    Computer c = node.toComputer();
                    if (c != null && c.isOnline()) {
                        online++;
                    }
                }
                labels.add(new LabelEntry(label.getName(), e.getValue()[0], e.getValue()[1],
                        total, busy, label.getIdleExecutors(), online, label.getNodes().size()));
            }
            labels.sort((a, b) -> Integer.compare(b.queued, a.queued));
            return new Snapshot(now, j.isQuietingDown(), Collections.unmodifiableList(queue),
                    Collections.unmodifiableList(agents), Collections.unmodifiableList(labels));
        }

        private static QueueEntry queueEntry(Queue.Item item, long now) {
            String state;
            long quietUntil = 0;
            String why = null;
            if (item instanceof Queue.WaitingItem waiting) {
                state = "waiting";
                quietUntil = waiting.timestamp.getTimeInMillis();
                if (quietUntil <= now) {
                    // Its quiet period is over, so the reason it is still waiting doesn't mention a countdown
                    why = item.getWhy();
                    quietUntil = 0;
                }
            } else {
                if (item instanceof Queue.BlockedItem) {
                    state = "blocked";
                } else if (item instanceof Queue.BuildableItem buildable && buildable.isPending()) {
                    state = "pending";
                } else {
                    state = "buildable";
                }
                CauseOfBlockage cause = item.getCauseOfBlockage();
                why = cause != null ? cause.getShortDescription() : null;
            }
            Queue.Task task = item.task;
            Label label = item.getAssignedLabel();
            String name = task.getFullDisplayName();
            String labelName = label != null ? label.getName() : null;
            String causes = Util.fixEmptyAndTrim(item.getCausesDescription());
            boolean stuck = item.isStuck();
            return new QueueEntry(item, name, task.getUrl(), state, why, quietUntil, item.getInQueueSince(),
                    stuck, labelName, causes,
                    searchText(name, labelName, why, causes));
        }

        private static AgentEntry agentEntry(IComputer c, long now) {
            String state;
            String offlineReason = null;
            if (c.isOffline()) {
                if (c.isConnecting()) {
                    state = "connecting";
                } else {
                    state = "offline";
                    offlineReason = Util.fixEmptyAndTrim(plainText(c.getOfflineCauseReason()));
                    if (offlineReason == null && c.getOfflineCause() != null) {
                        offlineReason = Util.fixEmptyAndTrim(String.valueOf(c.getOfflineCause()));
                    }
                }
            } else if (!c.isAcceptingTasks()) {
                state = "suspended";
            } else {
                state = "online";
            }

            List<String> labels = new ArrayList<>();
            int executors = c.countExecutors();
            if (c instanceof Computer computer) {
                var node = computer.getNode();
                if (node != null) {
                    for (LabelAtom atom : node.getAssignedLabels()) {
                        if (!atom.isSelfLabel()) {
                            labels.add(atom.getName());
                        }
                    }
                }
            }

            List<ExecutorEntry> busyExecutors = new ArrayList<>();
            for (IDisplayExecutor de : c.getDisplayExecutors()) {
                IExecutor e = de.getExecutor();
                if (e.isIdle()) {
                    continue;
                }
                Queue.Executable exe = e.getCurrentExecutable();
                // From the executable read above, so that the task checked for permission is that build's
                ITask task = exe != null ? exe.getParent() : e.getParentTask();
                long elapsed = e.getElapsedTime();
                long estimate = exe != null ? exe.getEstimatedDuration() : -1;
                String taskName = task != null ? task.getFullDisplayName() : "";
                busyExecutors.add(new ExecutorEntry(e, de.getDisplayName(), exe, task, de.getUrl(),
                        exe != null ? startedAt(exe, now - elapsed) : 0, estimate, exe != null && e.isLikelyStuck(), exe == null,
                        searchText(taskName, exe != null ? exe.toString() : null)));
            }
            int busy = (int) busyExecutors.stream().filter(x -> !x.displayName.isEmpty()).count();

            String displayName = c.getDisplayName();
            return new AgentEntry(c, c.getName(), displayName, c.getUrl(), c.getIcon(), state, c.isConnected(),
                    offlineReason, labels, executors, busy, busyExecutors,
                    searchText(displayName, String.join(" ", labels), offlineReason));
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Rendering the shared state for one viewer

    /**
     * The queue items and agents a viewer asked for. Words match the same text the page searches, so that the page's
     * own search of what is sent agrees with the server's.
     *
     * @param words words that each must be in an item's or agent's text
     * @param queueState the state queue items must be in, as the page's filters name them, or null for any
     */
    record Search(List<String> words, @CheckForNull String queueState) {
        static Search of(@CheckForNull String q, @CheckForNull String queueState) {
            List<String> words = new ArrayList<>();
            if (q != null) {
                // Split as the page splits it, which counts any Unicode space as one
                for (String w : q.toLowerCase(Locale.ROOT).trim().split("(?U)\\s+")) {
                    if (!w.isEmpty()) {
                        words.add(w);
                    }
                }
            }
            return new Search(words, queueState);
        }

        boolean matches(QueueEntry e, @CheckForNull String params) {
            if (queueState != null) {
                boolean inState = switch (queueState) {
                    case "stuck" -> e.stuck;
                    case "blocked" -> e.state.equals("blocked");
                    case "buildable" -> e.state.equals("buildable") || e.state.equals("pending");
                    case "waiting" -> e.state.equals("waiting");
                    default -> true;
                };
                if (!inState) {
                    return false;
                }
            }
            return matches(e.searchText, params != null ? params.toLowerCase(Locale.ROOT) : null);
        }

        boolean matches(String... texts) {
            outer:
            for (String w : words) {
                for (String t : texts) {
                    if (t != null && t.contains(w)) {
                        continue outer;
                    }
                }
                return false;
            }
            return true;
        }
    }

    static JSONObject render(Snapshot s, Search search) {
        JSONObject json = new JSONObject();
        json.put("quietingDown", s.quietingDown);

        JSONArray queue = new JSONArray();
        int visible = 0;
        int stuck = 0;
        int blocked = 0;
        int buildable = 0;
        int waiting = 0;
        int matched = 0;
        // Counted from what the viewer may see, so a label doesn't give away jobs they can't
        Map<String, int[]> visibleByLabel = new LinkedHashMap<>();
        for (QueueEntry e : s.queue) {
            if (!canRead(e.item.task)) {
                continue;
            }
            visible++;
            if (e.stuck) {
                stuck++;
            }
            if (e.label != null) {
                int[] counts = visibleByLabel.computeIfAbsent(e.label, k -> new int[2]);
                counts[0]++;
                if (e.stuck) {
                    counts[1]++;
                }
            }
            switch (e.state) {
                case "blocked" -> blocked++;
                case "waiting" -> waiting++;
                default -> buildable++;
            }
            // Parameters are described as the viewer may see them, as a build parameter names a build they may not
            String params = search.words.isEmpty() ? null : params(e.item);
            if (!search.matches(e, params)) {
                continue;
            }
            matched++;
            if (queue.size() >= MAX_QUEUE_ITEMS) {
                continue;
            }
            if (search.words.isEmpty()) {
                params = params(e.item);
            }
            JSONObject o = new JSONObject();
            o.put("id", e.item.getId());
            o.put("name", e.name);
            o.put("url", e.url);
            o.put("state", e.state);
            putIfNotNull(o, "why", e.why);
            if (e.quietUntil > 0) {
                o.put("quietUntil", e.quietUntil);
            }
            o.put("since", e.since);
            if (e.stuck) {
                o.put("stuck", true);
            }
            putIfNotNull(o, "label", e.label);
            putIfNotNull(o, "params", params);
            putIfNotNull(o, "causes", e.causes);
            if (e.item.hasCancelPermission()) {
                o.put("cancellable", true);
            }
            queue.add(o);
        }
        json.put("queue", queue);

        JSONArray agents = new JSONArray();
        int totalExecutors = 0;
        int busyExecutors = 0;
        int online = 0;
        int offline = 0;
        // As the nodes page lists them for the viewer, in case an implementation of ComputerSource filters them
        Set<String> listed = new HashSet<>();
        for (IComputer c : new ComputerSet().getComputers()) {
            listed.add(c.getName());
        }
        for (AgentEntry a : s.agents) {
            if (!listed.contains(a.name)) {
                continue;
            }
            if (a.state.equals("offline") || a.state.equals("connecting")) {
                offline++;
            } else {
                online++;
            }
            // Capacity is what online agents have, including those not accepting new tasks, and the executors an
            // agent taken offline is still using to finish builds, so that use never exceeds it
            if (a.connected) {
                totalExecutors += a.state.equals("offline") ? a.busy : a.executors;
                busyExecutors += a.busy;
            }
            JSONArray executors = new JSONArray();
            boolean executorMatches = false;
            for (ExecutorEntry e : a.busyExecutors) {
                boolean readable = canRead(e.task);
                executorMatches |= readable && !search.words.isEmpty() && search.matches(e.searchText);
                executors.add(executor(a, e, readable));
            }
            if (!search.matches(a.searchText) && !executorMatches) {
                continue;
            }
            JSONObject o = new JSONObject();
            o.put("name", a.name);
            o.put("displayName", a.displayName);
            o.put("url", a.url);
            o.put("icon", a.icon);
            o.put("state", a.state);
            putIfNotNull(o, "offlineReason", a.offlineReason);
            o.put("labels", a.labels);
            o.put("executors", a.executors);
            o.put("busy", a.busy);
            o.put("running", executors);
            agents.add(o);
        }
        json.put("agents", agents);

        JSONArray labels = new JSONArray();
        for (LabelEntry l : s.labels) {
            int[] counts = visibleByLabel.get(l.name);
            if (counts == null) {
                continue;
            }
            JSONObject o = new JSONObject();
            o.put("name", l.name);
            o.put("queued", counts[0]);
            o.put("stuck", counts[1]);
            o.put("executors", l.total);
            o.put("busy", l.busy);
            o.put("idle", l.idle);
            o.put("online", l.online);
            o.put("nodes", l.nodes);
            labels.add(o);
        }
        json.put("labels", labels);

        JSONObject summary = new JSONObject();
        summary.put("queued", visible);
        summary.put("matched", matched);
        summary.put("shown", queue.size());
        summary.put("stuck", stuck);
        summary.put("blocked", blocked);
        summary.put("buildable", buildable);
        summary.put("waiting", waiting);
        summary.put("executors", totalExecutors);
        summary.put("busy", busyExecutors);
        summary.put("online", online);
        summary.put("offline", offline);
        json.put("summary", summary);
        return json;
    }

    private static JSONObject executor(AgentEntry agent, ExecutorEntry e, boolean readable) {
        JSONObject o = new JSONObject();
        o.put("executor", e.displayName);
        ITask task = e.task;
        if (!readable || task == null) {
            o.put("hidden", true);
            return o;
        }
        o.put("task", task.getFullDisplayName());
        o.put("taskUrl", task.getUrl());
        if (e.pending) {
            o.put("pending", true);
            return o;
        }
        Run<?, ?> run = run(e.executable);
        if (run != null) {
            o.put("build", run.getDisplayName());
            o.put("buildUrl", run.getUrl());
            o.put("icon", run.getIconColor().getIconName());
            o.put("iconAlt", run.getIconColor().getDescription());
        }
        o.put("startedAt", e.startedAt);
        if (e.estimatedDuration > 0) {
            o.put("estimatedDuration", e.estimatedDuration);
        }
        if (e.likelyStuck) {
            o.put("likelyStuck", true);
        }
        if (e.executor.hasStopPermission()) {
            String base = agent.url + e.url + "/";
            o.put("stopUrl", run != null
                    ? base + "stopBuild?runExtId=" + Util.rawEncode(run.getExternalizableId())
                    : base + "stop");
        }
        return o;
    }

    @CheckForNull
    private static String params(Queue.Item item) {
        try {
            return Util.fixEmptyAndTrim(item.getParams());
        } catch (RuntimeException e) {
            LOGGER.log(Level.FINE, e, () -> "Failed to describe the parameters of " + item);
            return null;
        }
    }

    /**
     * Offline causes give their reason as HTML; the page shows and searches it as text.
     */
    static String plainText(String html) {
        return html.replaceAll("<[^>]*>", "")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#039;", "'")
                .replace("&#39;", "'")
                .replace("&amp;", "&");
    }

    /**
     * When the executable started, as the build records it, so that it is the same each time the state is read.
     */
    private static long startedAt(Queue.Executable exe, long fromElapsed) {
        if (exe instanceof Run<?, ?> run && run.getStartTimeInMillis() > 0) {
            return run.getStartTimeInMillis();
        }
        // Part of a build, such as a node block of a Pipeline, which records no start time of its own
        return Math.round(fromElapsed / 1000.0) * 1000;
    }

    private static @CheckForNull Run<?, ?> run(@CheckForNull Queue.Executable exe) {
        while (exe != null) {
            if (exe instanceof Run<?, ?> run) {
                return run;
            }
            exe = exe.getParentExecutable();
        }
        return null;
    }

    /** As {@link Queue#getItems()} decides what a user may see. */
    private static boolean canRead(Queue.Task task) {
        return task instanceof AccessControlled ac && ac.hasPermission(Item.READ);
    }

    /**
     * Whether the viewer may see what an executor is working on. A subtask a plugin adds to a job, for example, isn't
     * access controlled itself, so the job it belongs to must be readable too.
     */
    private static boolean canRead(@CheckForNull ITask task) {
        if (task == null || !task.hasReadPermission()) {
            return false;
        }
        if (task instanceof SubTask subTask) {
            Queue.Task owner = subTask.getOwnerTask();
            return owner == task || owner.hasReadPermission();
        }
        return true;
    }

    private static void putIfNotNull(JSONObject o, String key, @CheckForNull Object value) {
        if (value != null) {
            o.put(key, value);
        }
    }

    private static String searchText(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p != null) {
                b.append(p.toLowerCase(Locale.ROOT)).append('\n');
            }
        }
        return b.toString();
    }

    private static String digest(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body), 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}

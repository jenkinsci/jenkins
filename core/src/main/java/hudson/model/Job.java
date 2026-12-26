/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi, Martin Eigenbrodt, Matthew R. Harrah, Red Hat, Inc., Stephen Connolly, Tom Huybrechts, CloudBees, Inc.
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

package hudson.model;

import static jakarta.servlet.http.HttpServletResponse.SC_BAD_REQUEST;
import static jakarta.servlet.http.HttpServletResponse.SC_NO_CONTENT;

import com.infradna.tool.bridge_method_injector.WithBridgeMethods;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.BulkChange;
import hudson.EnvVars;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.ExtensionPoint;
import hudson.FeedAdapter;
import hudson.PermalinkList;
import hudson.Util;
import hudson.cli.declarative.CLIResolver;
import hudson.model.Descriptor.FormException;
import hudson.model.Fingerprint.Range;
import hudson.model.Fingerprint.RangeSet;
import hudson.model.PermalinkProjectAction.Permalink;
import hudson.model.listeners.ItemListener;
import hudson.scm.ChangeLogSet;
import hudson.scm.SCM;
import hudson.search.QuickSilver;
import hudson.search.SearchIndex;
import hudson.search.SearchIndexBuilder;
import hudson.search.SearchItem;
import hudson.search.SearchItems;
import hudson.search.SearchMatcher;
import hudson.security.ACL;
import hudson.tasks.LogRotator;
import hudson.util.AlternativeUiTextProvider;
import hudson.util.ChartUtil;
import hudson.util.ColorPalette;
import hudson.util.CopyOnWriteList;
import hudson.util.DataSetBuilder;
import hudson.util.DescribableList;
import hudson.util.FormApply;
import hudson.util.Graph;
import hudson.util.ProcessTree;
import hudson.util.RunList;
import hudson.util.ShiftedCategoryAxis;
import hudson.util.StackedAreaRenderer2;
import hudson.util.TextFile;
import hudson.widgets.HistoryWidget;
import hudson.widgets.HistoryWidget.Adapter;
import hudson.widgets.Widget;
import io.jenkins.servlet.ServletExceptionWrapper;
import jakarta.servlet.ServletException;
import java.awt.Color;
import java.awt.Paint;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import jenkins.model.BuildDiscarder;
import jenkins.model.BuildDiscarderProperty;
import jenkins.model.DirectlyModifiableTopLevelItemGroup;
import jenkins.model.HistoricalBuild;
import jenkins.model.Jenkins;
import jenkins.model.JenkinsLocationConfiguration;
import jenkins.model.ModelObjectWithChildren;
import jenkins.model.PeepholePermalink;
import jenkins.model.ProjectNamingStrategy;
import jenkins.model.Tab;
import jenkins.model.details.Detail;
import jenkins.model.details.DetailFactory;
import jenkins.model.details.DownstreamProjectsDetail;
import jenkins.model.details.ProjectNameDetail;
import jenkins.model.details.UpstreamProjectsDetail;
import jenkins.model.lazy.LazyBuildMixIn;
import jenkins.scm.RunWithSCM;
import jenkins.search.SearchScope;
import jenkins.security.HexStringConfidentialKey;
import jenkins.security.XStreamNotDeserializable;
import jenkins.security.stapler.StaplerNotDispatchable;
import jenkins.triggers.SCMTriggerItem;
import jenkins.util.Timer;
import jenkins.util.io.PathRemover;
import jenkins.widgets.BuildTimeTrend;
import jenkins.widgets.HasWidgets;
import net.sf.json.JSONException;
import net.sf.json.JSONObject;
import org.apache.commons.io.FileUtils;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.CategoryAxis;
import org.jfree.chart.axis.CategoryLabelPositions;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.plot.PlotOrientation;
import org.jfree.chart.renderer.category.StackedAreaRenderer;
import org.jfree.data.category.CategoryDataset;
import org.jfree.ui.RectangleInsets;
import org.jvnet.localizer.Localizable;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.DoNotUse;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.args4j.Argument;
import org.kohsuke.args4j.CmdLineException;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerOverridable;
import org.kohsuke.stapler.StaplerRequest;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.export.Exported;
import org.kohsuke.stapler.interceptor.RequirePOST;
import org.kohsuke.stapler.verb.GET;
import org.kohsuke.stapler.verb.POST;

/**
 * A job is an runnable entity under the monitoring of Hudson.
 *
 * <p>
 * Every time it "runs", it will be recorded as a {@link Run} object.
 *
 * <p>
 * To create a custom job type, extend {@link TopLevelItemDescriptor} and put {@link Extension} on it.
 *
 * @author Kohsuke Kawaguchi
 */
public abstract class Job<JobT extends Job<JobT, RunT>, RunT extends Run<JobT, RunT>>
        extends AbstractItem implements ExtensionPoint, StaplerOverridable, ModelObjectWithChildren, HasWidgets, SearchScope {

    private static final Logger LOGGER = Logger.getLogger(Job.class.getName());

    private static final int MAX_SCOPED_BUILD_RESULTS = 10;

    /**
     * Next build number. Kept in a separate file because this is the only
     * information that gets updated often. This allows the rest of the
     * configuration to be in the VCS.
     * <p>
     * In 1.28 and earlier, this field was stored in the project configuration
     * file, so even though this is marked as transient, don't move it around.
     */
    // TODO Mark @XStreamNotDeserializable and review #onLoad
    protected transient volatile int nextBuildNumber = 1;

    /**
     * Guards read-modify-write access to {@link #nextBuildNumber}, instead of synchronizing on
     * {@code this}. Build number assignment happens on every build, from {@link Executor#run}
     * while it holds {@link Queue#lock}; synchronizing on the job's own monitor there would risk
     * a lock-ordering deadlock against any code that acquires {@link Queue#lock} while already
     * holding that monitor. This dedicated lock is never needed by anything
     * that also needs {@link Queue#lock}, so it carries no equivalent risk -- but only as long as
     * nothing to do with it ever has to fall back to synchronizing on {@code this}, which is why
     * this is a field initializer (always run for normally-constructed jobs) rather than lazily
     * created on first use: a lazy-init fallback would itself need to synchronize on {@code this}
     * for a newly constructed job's first build, recreating the exact hazard this exists to avoid.
     *
     * <p>Deliberately not {@code final}: XStream deserialization (loading a job from
     * {@code config.xml}, including {@link #onCopiedFrom}) bypasses the constructor and field
     * initializers entirely, which would leave this {@code null} for existing jobs predating this
     * field. {@link #onLoad} and {@link #onCopiedFrom} each fix it up with a plain, unsynchronized
     * null check -- safe because neither runs concurrently with a build of the same job, the same
     * way {@link #onLoad} already fixes up {@link #properties} for objects that predate that field.
     *
     * <p>Lock order: {@link AbstractItem#renameTo} takes this inside the job's own monitor (see
     * {@link #getRenameLock}), so code holding this lock must never acquire the job's or its parent's
     * monitor, nor {@link Queue#lock}.
     *
     * <p>{@code @XStreamNotDeserializable} even though {@code RobustReflectionConverter} already
     * refuses by default to deserialize into any {@code Object}-typed field (it would throw rather
     * than replace this instance, unless the site has opted into the {@code ALLOW_ALL_OBJECT_FIELDS}
     * escape hatch): that default-refusal depends on a system property staying at its default, so
     * this annotation is a second, independent line of defense -- consistent with the two counters
     * below, which need it for the more direct reason that they aren't Object-typed and so have no
     * such built-in refusal at all.
     */
    @XStreamNotDeserializable
    private transient volatile Object nextBuildNumberLock = new Object();

    /**
     * Highest number handed out by {@link #assignBuildNumber} since this object was created or loaded,
     * guarded by {@link #nextBuildNumberLock}. A build is not visible to {@link #getLastBuild} until
     * after its number is assigned, so {@link #updateNextBuildNumber} also checks this to avoid
     * rewinding onto a number that a build being created already holds.
     */
    @XStreamNotDeserializable
    private transient int highestAssignedBuildNumber;

    /**
     * Builds currently inside {@link LazyBuildMixIn#newBuild}, guarded by {@link #nextBuildNumberLock}.
     * Such a build has already resolved its directory from the job's name but may not have created it
     * yet, so {@link #renameTo} refuses to move the job meanwhile.
     */
    @XStreamNotDeserializable
    private transient int buildsBeingCreated;

    /**
     * Newly copied jobs get this flag set, so that Hudson doesn't try to run the job until its configuration
     * is saved once.
     */
    @XStreamNotDeserializable
    private transient volatile boolean holdOffBuildUntilSave;

    /**
     * {@link ItemListener}s can, and do, modify the job with a corresponding save which will clear
     * {@link #holdOffBuildUntilSave} prematurely. The {@link LastItemListener} is responsible for
     * clearing this flag as the last item listener.
     */
    @XStreamNotDeserializable
    private transient volatile boolean holdOffBuildUntilUserSave;

    /** @deprecated Replaced by {@link BuildDiscarderProperty} */
    @Deprecated
    private volatile BuildDiscarder logRotator;

    /**
     * Not all plugins are good at calculating their health report quickly.
     * These fields are used to cache the health reports to speed up rendering
     * the main page.
     */
    private transient Integer cachedBuildHealthReportsBuildNumber = null;
    private transient List<HealthReport> cachedBuildHealthReports = null;

    boolean keepDependencies;

    /**
     * List of properties configured for this project.
     */
    // this should have been DescribableList but now it's too late
    protected CopyOnWriteList<JobProperty<? super JobT>> properties = new CopyOnWriteList<>();

    protected Job(ItemGroup parent, String name) {
        super(parent, name);
    }

    @Override
    public synchronized void save() throws IOException {
        super.save();
        holdOffBuildUntilSave = holdOffBuildUntilUserSave;
    }

    @Override
    public void onLoad(ItemGroup<? extends Item> parent, String name)
            throws IOException {
        super.onLoad(parent, name);

        if (nextBuildNumberLock == null) { // XStream deserialization bypasses the field initializer
            nextBuildNumberLock = new Object();
        }

        // see https://github.com/jenkinsci/jenkins/pull/10456#issuecomment-2748112449
        // This code can be deleted after several Jenkins releases,
        // when it is likely that everyone is running a version equal or higher to this version.
        var buildDirPath = getBuildDir().toPath();
        Path legacyIds = buildDirPath.resolve("legacyIds");
        if (Files.exists(legacyIds)) {
            LOGGER.info("Deleting legacyIds file in " + buildDirPath + ". See https://issues.jenkins"
                        + ".io/browse/JENKINS-75465 for more information.");
            Files.delete(legacyIds);
        }

        TextFile f = getNextBuildNumberFile();
        if (f.exists()) {
            try {
                synchronized (nextBuildNumberLock) {
                    this.nextBuildNumber = Integer.parseInt(f.readTrim());
                }
            } catch (NumberFormatException e) {
                LOGGER.log(Level.WARNING, "Corruption in {0}: {1}", new Object[] {f, e});
                RunT lB = getLastBuild();
                synchronized (nextBuildNumberLock) {
                    this.nextBuildNumber = lB != null ? lB.getNumber() + 1 : 1;
                }
                saveNextBuildNumber();
            }
        } else if (nextBuildNumber == 0) {
            synchronized (nextBuildNumberLock) {
                nextBuildNumber = 1;
            }
        }

        if (properties == null) // didn't exist < 1.72
            properties = new CopyOnWriteList<>();

        for (JobProperty p : properties)
            p.setOwner(this);
    }

    @Override
    @SuppressFBWarnings(
            value = "ML_SYNC_ON_UPDATED_FIELD",
            justification = "The field is only null right after XStream deserialization, and a copied job cannot be building yet; see nextBuildNumberLock.")
    public void onCopiedFrom(Item src) {
        super.onCopiedFrom(src);
        if (nextBuildNumberLock == null) { // XStream deserialization bypasses the field initializer
            nextBuildNumberLock = new Object();
        }
        synchronized (nextBuildNumberLock) {
            this.nextBuildNumber = 1; // reset the next build number
        }
        synchronized (this) {
            this.holdOffBuildUntilUserSave = true;
            this.holdOffBuildUntilSave = this.holdOffBuildUntilUserSave;
        }
    }

    @Extension(ordinal = -Double.MAX_VALUE)
    public static class LastItemListener extends ItemListener {

        @Override
        public void onCopied(Item src, Item item) {
            // If any of the other ItemListeners modify the job, they effect
            // a save, which will clear the holdOffBuildUntilUserSave and
            // causing a regression of JENKINS-2494
            if (item instanceof Job job) {
                synchronized (job) {
                    job.holdOffBuildUntilUserSave = false;
                }
            }
        }
    }

    /*package*/ TextFile getNextBuildNumberFile() {
        return new TextFile(new File(this.getRootDir(), "nextBuildNumber"));
    }

    public synchronized boolean isHoldOffBuildUntilSave() {
        return holdOffBuildUntilSave;
    }

    protected void saveNextBuildNumber() throws IOException {
        synchronized (nextBuildNumberLock) {
            if (nextBuildNumber == 0) { // JENKINS-3361
                nextBuildNumber = 1;
            }
            getNextBuildNumberFile().write(String.valueOf(nextBuildNumber) + '\n');
        }
    }

    @Exported
    public boolean isInQueue() {
        return false;
    }

    /**
     * If this job is in the build queue, return its item.
     * @return the queue item, or {@code null} if this job is not queued
     */
    @Exported
    @CheckForNull
    public Queue.Item getQueueItem() {
        return null;
    }

    /**
     * Returns true if a build of this project is in progress.
     */
    public boolean isBuilding() {
        RunT b = getLastBuild();
        return b != null && b.isBuilding();
    }

    /**
     * Returns true if the log file is still being updated.
     */
    public boolean isLogUpdated() {
        RunT b = getLastBuild();
        return b != null && b.isLogUpdated();
    }

    @Override
    public String getPronoun() {
        return AlternativeUiTextProvider.get(PRONOUN, this, Messages.Job_Pronoun());
    }

    /**
     * Returns whether the name of this job can be changed by user.
     */
    @Override
    public boolean isNameEditable() {
        return true;
    }

    /**
     * If true, it will keep all the build logs of dependency components.
     * (This really only makes sense in {@link AbstractProject} but historically it was defined here.)
     */
    @Exported
    public boolean isKeepDependencies() {
        return keepDependencies;
    }

    /**
     * Allocates a new build number.
     * @see BuildNumberAssigner
     */
    public int assignBuildNumber() throws IOException {
        BuildNumberAssigner assigner = ExtensionList.lookupFirst(BuildNumberAssigner.class);
        // Held across the assigner so that updateNextBuildNumber can never observe a number that has
        // been handed out but not yet recorded, whichever assigner is in use.
        synchronized (nextBuildNumberLock) {
            int r = assigner.assignBuildNumber(this, this::saveNextBuildNumber);
            highestAssignedBuildNumber = Math.max(highestAssignedBuildNumber, r);
            return r;
        }
    }

    /**
     * Alternate strategy for assigning build numbers.
     */
    @Restricted(Beta.class)
    public interface BuildNumberAssigner extends ExtensionPoint {
        /**
         * Implementation of {@link Job#assignBuildNumber}.
         * Always called with the job's private build-number lock held (and normally, from an executor,
         * with {@link Queue#lock} held too), so it must not call anything that synchronizes on the job
         * or its parent (such as {@link Job#save}), or it can deadlock against a concurrent rename.
         */
        int assignBuildNumber(Job<?, ?> job, SaveNextBuildNumber saveNextBuildNumber) throws IOException;

        /**
         * Provides an externally accessible alias for {@link Job#saveNextBuildNumber}, which is {@code protected}.
         * ({@link #getNextBuildNumber} and {@link #fastUpdateNextBuildNumber} are already accessible.)
         */

        interface SaveNextBuildNumber {
            void call() throws IOException;
        }
    }

    @Restricted(DoNotUse.class)
    @Extension(ordinal = -1000)
    public static final class DefaultBuildNumberAssigner implements BuildNumberAssigner {
        @Override
        public int assignBuildNumber(Job<?, ?> job, SaveNextBuildNumber saveNextBuildNumber) throws IOException {
            // Not synchronized on `job` itself: this runs from Executor#run while Queue#lock is
            // held, and the job's own monitor can be held elsewhere (e.g. during doConfigSubmit)
            // by code that in turn needs Queue#lock -- see Job#nextBuildNumberLock.
            synchronized (job.nextBuildNumberLock) {
                int r = job.nextBuildNumber++;
                saveNextBuildNumber.call();
                return r;
            }
        }
    }

    /**
     * Peeks the next build number.
     */
    @Exported
    public int getNextBuildNumber() {
        return nextBuildNumber;
    }

    /**
     * Builds up the environment variable map that's sufficient to identify a process
     * as ours. This is used to kill run-away processes via {@link ProcessTree#killAll(Map)}.
     */
    public EnvVars getCharacteristicEnvVars() {
        EnvVars env = new EnvVars();
        env.put("JENKINS_SERVER_COOKIE", SERVER_COOKIE.get());
        env.put("HUDSON_SERVER_COOKIE", SERVER_COOKIE.get()); // Legacy compatibility
        env.put("JOB_NAME", getFullName());
        env.put("JOB_BASE_NAME", getName());
        return env;
    }

    /**
     * Creates an environment variable override for launching processes for this project.
     *
     * <p>
     * This is for process launching outside the build execution (such as polling, tagging, deployment, etc.)
     * that happens in a context of a specific job.
     *
     * @param node
     *      Node to eventually run a process on. The implementation must cope with this parameter being null
     *      (in which case none of the node specific properties would be reflected in the resulting override.)
     */
    public @NonNull EnvVars getEnvironment(@CheckForNull Node node, @NonNull TaskListener listener) throws IOException, InterruptedException {
        EnvVars env = new EnvVars();

        if (node != null) {
            final Computer computer = node.toComputer();
            if (computer != null) {
                // we need to get computer environment to inherit platform details
                env = computer.getEnvironment();
                env.putAll(computer.buildEnvironment(listener));
            }
        }

        env.putAll(getCharacteristicEnvVars());

        // servlet container may have set CLASSPATH in its launch script,
        // so don't let that inherit to the new child process.
        // see http://www.nabble.com/Run-Job-with-JDK-1.4.2-tf4468601.html
        env.put("CLASSPATH", "");

        // apply them in a reverse order so that higher ordinal ones can modify values added by lower ordinal ones
        for (EnvironmentContributor ec : EnvironmentContributor.all().reverseView())
            ec.buildEnvironmentFor(this, env, listener);


        return env;
    }

    /**
     * Programmatically updates the next build number.
     *
     * <p>
     * Much of Hudson assumes that the build number is unique and monotonic, so
     * this method can only accept a new value that's bigger than
     * {@link #getLastBuild()} returns. Otherwise it'll be no-op.
     * It is likewise a no-op for any value not bigger than the highest number already handed out by
     * {@link #assignBuildNumber} since this job was loaded, even if that build was never recorded.
     *
     * @since 1.199 (before that, this method was package private.)
     */
    public void updateNextBuildNumber(int next) throws IOException {
        // Read outside the lock: it may lazy-load builds (running arbitrary onLoad code), and a stale
        // value is harmless because every number assigned since load is covered by highestAssignedBuildNumber.
        RunT lb = getLastBuild();
        synchronized (nextBuildNumberLock) {
            int floor = Math.max(lb != null ? lb.getNumber() : 0, highestAssignedBuildNumber);
            if (next > floor) {
                this.nextBuildNumber = next;
                saveNextBuildNumber();
            }
        }
    }

    /**
     * Unconditionally sets the value of {@link #getNextBuildNumber}.
     * Unlike {@link #updateNextBuildNumber} this does not save the number on disk,
     * and does not check {@link #getLastBuild}.
     */
    @Restricted(Beta.class)
    public void fastUpdateNextBuildNumber(int nextBuildNumber) {
        this.nextBuildNumber = nextBuildNumber;
    }

    /**
     * Returns the configured build discarder for this job, via {@link BuildDiscarderProperty}, or null if none.
     */
    @CheckForNull
    public synchronized BuildDiscarder getBuildDiscarder() {
        BuildDiscarderProperty prop = _getProperty(BuildDiscarderProperty.class);
        return prop != null ? prop.getStrategy() : /* settings compatibility */ logRotator;
    }

    public synchronized void setBuildDiscarder(BuildDiscarder bd) throws IOException {
        try (BulkChange bc = new BulkChange(this)) {
            removeProperty(BuildDiscarderProperty.class);
            if (bd != null) {
                addProperty(new BuildDiscarderProperty(bd));
            }
            bc.commit();
        }
    }

    /**
     * Left for backward compatibility. Returns non-null if and only
     * if {@link LogRotator} is configured as {@link BuildDiscarder}.
     *
     * @deprecated as of 1.503
     *      Use {@link #getBuildDiscarder()}.
     */
    @Deprecated
    @CheckForNull
    public LogRotator getLogRotator() {
        BuildDiscarder buildDiscarder = getBuildDiscarder();
        return buildDiscarder instanceof LogRotator ? (LogRotator) buildDiscarder : null;
    }

    /**
     * @deprecated as of 1.503
     *      Use {@link #setBuildDiscarder(BuildDiscarder)}
     */
    @Deprecated
    public void setLogRotator(LogRotator logRotator) throws IOException {
        setBuildDiscarder(logRotator);
    }

    /**
     * Perform log rotation.
     */
    public void logRotate() throws IOException, InterruptedException {
        BuildDiscarder bd = getBuildDiscarder();
        if (bd != null)
            bd.perform(this);
    }

    /**
     * True if this instance supports log rotation configuration.
     */
    public boolean supportsLogRotator() {
        return true;
    }

    @Override
    public String getSearchIcon() {
        return "symbol-status-" +  this.getIconColor().getIconName();
    }

    @NonNull
    @Override
    @Restricted(Beta.class)
    public SearchIndex getScopedSearchIndex() {
        return new SearchIndex() {
            @Override
            public void find(String token, List<SearchItem> result) {
            }

            @Override
            public void suggest(String token, List<SearchItem> result) {
                RunT exactMatch = getBuildByToken(token);
                if (exactMatch != null) {
                    result.add(exactMatch);
                }

                SearchMatcher matcher = SearchMatcher.of(token);
                getBuilds().limit(getSearch().getMaxSearchSize()).stream()
                        .filter(run -> run != exactMatch && matcher.matches(run.getDisplayName()))
                        .limit(MAX_SCOPED_BUILD_RESULTS)
                        .forEach(result::add);
            }
        };
    }

    @CheckForNull
    private RunT getBuildByToken(String token) {
        String number = token.startsWith("#") ? token.substring(1) : token;
        try {
            return getBuildByNumber(Integer.parseInt(number));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    protected SearchIndexBuilder makeSearchIndex() {
        return super.makeSearchIndex().add(new SearchIndex() {
            @Override
            public void find(String token, List<SearchItem> result) {
                Run b = getBuildByToken(token);
                if (b == null)
                    return; // no such build
                result.add(SearchItems.create("#" + b.getNumber(), "" + b.getNumber(), b));
            }

            @Override
            public void suggest(String token, List<SearchItem> result) {
                find(token, result);
            }
        });
    }

    @Override
    public Collection<? extends Job> getAllJobs() {
        return Set.of(this);
    }

    /**
     * Adds {@link JobProperty}.
     *
     * @since 1.188
     */
    public void addProperty(JobProperty<? super JobT> jobProp) throws IOException {
        ((JobProperty) jobProp).setOwner(this);
        properties.add(jobProp);
        save();
    }

    /**
     * Removes {@link JobProperty}
     *
     * @since 1.279
     */
    public void removeProperty(JobProperty<? super JobT> jobProp) throws IOException {
        properties.remove(jobProp);
        save();
    }

    /**
     * Removes the property of the given type.
     *
     * @return
     *      The property that was just removed, or {@code null} if no property of this type was configured.
     * @since 1.279
     */
    @CheckForNull
    public <T extends JobProperty> T removeProperty(Class<T> clazz) throws IOException {
        for (JobProperty<? super JobT> p : properties) {
            if (clazz.isInstance(p)) {
                removeProperty(p);
                return clazz.cast(p);
            }
        }
        return null;
    }

    /**
     * Gets all the job properties configured for this job.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Map<JobPropertyDescriptor, JobProperty<? super JobT>> getProperties() {
        Map result = Descriptor.toMap((Iterable) properties);
        if (logRotator != null) {
            result.put(Jenkins.get().getDescriptorByType(BuildDiscarderProperty.DescriptorImpl.class), new BuildDiscarderProperty(logRotator));
        }
        return result;
    }

    /**
     * List of all {@link JobProperty} exposed primarily for the remoting API.
     * @since 1.282
     */
    @Exported(name = "property", inline = true)
    public List<JobProperty<? super JobT>> getAllProperties() {
        return properties.getView();
    }

    /**
     * Gets the specific property, or null if the property is not configured for
     * this job.
     */
    @CheckForNull
    public <T extends JobProperty> T getProperty(Class<T> clazz) {
        if (clazz == BuildDiscarderProperty.class && logRotator != null) {
            return clazz.cast(new BuildDiscarderProperty(logRotator));
        }
        return _getProperty(clazz);
    }

    @CheckForNull
    private <T extends JobProperty> T _getProperty(Class<T> clazz) {
        for (JobProperty p : properties) {
            if (clazz.isInstance(p))
                return clazz.cast(p);
        }
        return null;
    }

    /**
     * Bind {@link JobProperty}s to URL spaces.
     *
     * @return the property with the given class name, or {@code null} if none is configured
     * @since 1.403
     */
    @CheckForNull
    public JobProperty getProperty(String className) {
        for (JobProperty p : properties)
            if (p.getClass().getName().equals(className))
                return p;
        return null;
    }

    /**
     * Overrides from job properties.
     * @see JobProperty#getJobOverrides
     */
    @Override
    public Collection<?> getOverrides() {
        List<Object> r = new ArrayList<>();
        for (JobProperty<? super JobT> p : properties)
            r.addAll(p.getJobOverrides());
        return r;
    }

    /**
     * @deprecated Remove any override, history widget is now created via {@link jenkins.widgets.WidgetFactory} implementation.
     */
    @Deprecated(forRemoval = true, since = "2.410")
    protected HistoryWidget createHistoryWidget() {
        throw new IllegalStateException("HistoryWidget is now created via WidgetFactory implementation");
    }

    public static final HistoryWidget.Adapter<HistoricalBuild> HISTORY_ADAPTER = new Adapter<>() {
        @Override
        public int compare(HistoricalBuild record, String key) {
            try {
                int k = Integer.parseInt(key);
                return record.getNumber() - k;
            } catch (NumberFormatException nfe) {
                return String.valueOf(record.getNumber()).compareTo(key);
            }
        }

        @Override
        public String getKey(HistoricalBuild record) {
            return String.valueOf(record.getNumber());
        }

        @Override
        public boolean isBuilding(HistoricalBuild record) {
            return record.isBuilding();
        }

        @Override
        public String getNextKey(String key) {
            try {
                int k = Integer.parseInt(key);
                return String.valueOf(k + 1);
            } catch (NumberFormatException nfe) {
                return "-unable to determine next key-";
            }
        }
    };

    /**
     * Build-number assignment writes {@code nextBuildNumber} into the root directory under
     * {@link #nextBuildNumberLock} rather than this job's monitor, so a rename must also hold that
     * lock while moving the directory, or its fallback copy could overwrite a freshly saved number.
     */
    @Override
    Object getRenameLock() {
        return nextBuildNumberLock;
    }

    @Override
    void checkRootDirMovable() {
        if (buildsBeingCreated > 0) {
            throw new Failure(Messages.Job_NoRenameWhileBuilding());
        }
    }

    @Restricted(NoExternalUse.class)
    public void beginBuildCreation() {
        synchronized (nextBuildNumberLock) {
            buildsBeingCreated++;
        }
    }

    @Restricted(NoExternalUse.class)
    public void endBuildCreation() {
        synchronized (nextBuildNumberLock) {
            buildsBeingCreated--;
        }
    }

    /**
     * Renames a job.
     */
    @Override
    public void renameTo(String newName) throws IOException {
        File oldBuildDir = getBuildDir();
        super.renameTo(newName);
        File newBuildDir = getBuildDir();
        if (Files.isDirectory(Util.fileToPath(oldBuildDir)) && !Files.isDirectory(Util.fileToPath(newBuildDir))) {
            Util.createDirectories(Util.fileToPath(newBuildDir.getParentFile()));
            Files.move(Util.fileToPath(oldBuildDir), Util.fileToPath(newBuildDir));
        }
        Run.relocateIncompleteDeletions(oldBuildDir.toPath(), newBuildDir.toPath());
    }

    @Override
    public void movedTo(DirectlyModifiableTopLevelItemGroup destination, AbstractItem newItem, File destDir) throws IOException {
        File oldBuildDir = getBuildDir();
        super.movedTo(destination, newItem, destDir);
        File newBuildDir = getBuildDir();
        if (oldBuildDir.isDirectory()) {
            FileUtils.moveDirectory(oldBuildDir, newBuildDir);
        }
        Run.relocateIncompleteDeletions(oldBuildDir.toPath(), newBuildDir.toPath());
    }

    @Override public void delete() throws IOException, InterruptedException {
        Path buildDir = getBuildDir().toPath();
        super.delete();
        Run.clearIncompleteDeletionsForBuildsDir(buildDir);
        clearScannedOrphanBuildsDir(buildDir);
        Util.deleteRecursive(getBuildDir());
    }

    @Restricted(NoExternalUse.class)
    @Extension
    public static class SubItemBuildsLocationImpl extends ItemListener {
        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            final Jenkins jenkins = Jenkins.get();
            if (!jenkins.isDefaultBuildDir() && item instanceof Job) {
                File newBuildDir = ((Job) item).getBuildDir();
                try {
                    if (!Util.isDescendant(item.getRootDir(), newBuildDir)) {
                        //OK builds are stored somewhere outside of the item's root, so none of the other move operations has probably moved it.
                        //So let's try even though we lack some information
                        String oldBuildsDir = Jenkins.expandVariablesForDirectory(jenkins.getRawBuildsDir(), oldFullName, "<NOPE>");
                        if (oldBuildsDir.contains("<NOPE>")) {
                            LOGGER.severe(String.format("Builds directory for job %1$s appears to be outside of item root," +
                                    " but somehow still containing the item root path, which is unknown. Cannot move builds from %2$s to %1$s.", newFullName, oldFullName));
                        } else {
                            File oldDir = new File(oldBuildsDir);
                            if (oldDir.isDirectory()) {
                                try {
                                    FileUtils.moveDirectory(oldDir, newBuildDir);
                                } catch (IOException e) {
                                    LOGGER.log(Level.SEVERE, String.format("Failed to move %s to %s", oldBuildsDir, newBuildDir.getAbsolutePath()), e);
                                }
                            }
                        }
                    }
                } catch (IOException e) {
                    LOGGER.log(Level.WARNING, "Failed to inspect " + item.getRootDir() + ". Builds might not be moved.", e);
                }
            }
        }
    }

    /**
     * Returns true if we should display "build now" icon
     */
    @Exported
    public abstract boolean isBuildable();

    /**
     * Gets the read-only view of all the builds.
     *
     * @return never null. The first entry is the latest build.
     */
    @Exported(name = "allBuilds", visibility = -2)
    @WithBridgeMethods(List.class)
    public RunList<RunT> getBuilds() {
        return RunList.fromRuns(_getRuns().values());
    }

    /**
     * Gets the read-only view of the recent builds.
     *
     * @since 1.485
     */
    @Exported(name = "builds")
    public RunList<RunT> getNewBuilds() {
        return getBuilds().limit(100);
    }

    /**
     * Obtains all the {@link Run}s whose build numbers matches the given {@link RangeSet}.
     */
    public synchronized List<RunT> getBuilds(RangeSet rs) {
        List<RunT> builds = new ArrayList<>();

        for (Range r : rs.getRanges()) {
            for (RunT b = getNearestBuild(r.start); b != null && b.getNumber() < r.end; b = b.getNextBuild()) {
                builds.add(b);
            }
        }

        return builds;
    }

    /**
     * Gets all the builds in a map.
     */
    public SortedMap<Integer, RunT> getBuildsAsMap() {
        return Collections.unmodifiableSortedMap(_getRuns());
    }

    /**
     * Looks up a build by its ID.
     * @return the build, or {@code null} if no build has this ID
     * @see LazyBuildMixIn#getBuild
     */
    @CheckForNull
    public RunT getBuild(String id) {
        for (RunT r : _getRuns().values()) {
            if (r.getId().equals(id))
                return r;
        }
        return null;
    }

    /**
     * @param n
     *            The build number.
     * @return null if no such build exists.
     * @see Run#getNumber()
     * @see LazyBuildMixIn#getBuildByNumber
     */
    @CheckForNull
    public RunT getBuildByNumber(int n) {
        return _getRuns().get(n);
    }

    /**
     * Obtains a list of builds, in the descending order, that are within the specified time range [start,end).
     *
     * @return can be empty but never null.
     * @deprecated
     *      as of 1.372. Should just do {@code getBuilds().byTimestamp(s,e)} to avoid code bloat in {@link Job}.
     */
    @WithBridgeMethods(List.class)
    @Deprecated
    public RunList<RunT> getBuildsByTimestamp(long start, long end) {
        return getBuilds().byTimestamp(start, end);
    }

    @CLIResolver
    public RunT getBuildForCLI(@Argument(required = true, metaVar = "BUILD#", usage = "Build number") String id) throws CmdLineException {
        try {
            int n = Integer.parseInt(id);
            RunT r = getBuildByNumber(n);
            if (r == null)
                throw new CmdLineException(null, "No such build '#" + n + "' exists");
            return r;
        } catch (NumberFormatException e) {
            throw new CmdLineException(null, id + "is not a number", e);
        }
    }

    /**
     * Gets the oldest build #m that satisfies {@code m ≥ n}.
     *
     * This is useful when you'd like to fetch a build but the exact build might
     * be already gone (deleted, rotated, etc.)
     * @return the oldest build at or after {@code n}, or {@code null} if none exists
     * @see LazyBuildMixIn#getNearestBuild
     */
    @CheckForNull
    public RunT getNearestBuild(int n) {
        SortedMap<Integer, ? extends RunT> m = _getRuns().headMap(n - 1); // the map should
                                                                          // include n, so n-1
        if (m.isEmpty())
            return null;
        return m.get(m.lastKey());
    }

    /**
     * Gets the newest build #m that satisfies {@code m ≤ n}.
     *
     * This is useful when you'd like to fetch a build but the exact build might
     * be already gone (deleted, rotated, etc.)
     * @return the newest build at or before {@code n}, or {@code null} if none exists
     * @see LazyBuildMixIn#getNearestOldBuild
     */
    @CheckForNull
    public RunT getNearestOldBuild(int n) {
        SortedMap<Integer, ? extends RunT> m = _getRuns().tailMap(n);
        if (m.isEmpty())
            return null;
        return m.get(m.firstKey());
    }

    /**
     * @since 2.475
     */
    @Override
    @CheckForNull
    public Object getDynamic(String token, StaplerRequest2 req,
                             StaplerResponse2 rsp) {
        try {
            // try to interpret the token as build number
            return getBuildByNumber(Integer.parseInt(token));
        } catch (NumberFormatException e) {
            // try to map that to widgets
            for (Widget w : getWidgets()) {
                if (w.getUrlName().equals(token))
                    return w;
            }

            // is this a permalink?
            for (Permalink p : getPermalinks()) {
                if (p.getId().equals(token))
                    return p.resolve(this);
            }

            return super.getDynamic(token, req, rsp);
        }
    }

    /**
     * Directory for storing {@link Run} records.
     * <p>
     * Some {@link Job}s may not have backing data store for {@link Run}s, but
     * those {@link Job}s that use file system for storing data should use this
     * directory for consistency.
     *
     * @see RunMap
     */
    public File getBuildDir() {
        // we use the null check variant so that people can write true unit tests with a mock ItemParent
        // and without a JenkinsRule. Such tests are of limited utility as there is a high risk of hitting
        // some code that needs the singleton, but for persistence migration test cases it makes sense to permit
        Jenkins j = Jenkins.getInstanceOrNull();
        if (j == null) {
            return new File(getRootDir(), "builds");
        }
        return j.getBuildDirFor(this);
    }

    /**
     * Gets all the runs.
     *
     * The resulting map must be treated immutable (by employing copy-on-write
     * semantics.) The map is descending order, with newest builds at the top.
     * @see LazyBuildMixIn#_getRuns
     */
    protected abstract SortedMap<Integer, ? extends RunT> _getRuns();

    /**
     * Called from {@link Run} to remove it from this job.
     *
     * The files are deleted already. So all the callee needs to do is to remove
     * a reference from this {@link Job}.
     * @see LazyBuildMixIn#removeRun
     */
    protected abstract void removeRun(RunT run);

    /**
     * Returns the newest build, or {@code null} if there are no builds.
     * @see LazyBuildMixIn#getLastBuild
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastBuild() {
        SortedMap<Integer, ? extends RunT> runs = _getRuns();

        if (runs.isEmpty())
            return null;
        return runs.get(runs.firstKey());
    }

    /**
     * Returns the oldest build in the record, or {@code null} if there are no builds.
     * @see LazyBuildMixIn#getFirstBuild
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getFirstBuild() {
        SortedMap<Integer, ? extends RunT> runs = _getRuns();

        if (runs.isEmpty())
            return null;
        return runs.get(runs.lastKey());
    }

    /**
     * Returns the last successful build, if any. Otherwise null. A successful build
     * would include either {@link Result#SUCCESS} or {@link Result#UNSTABLE}.
     *
     * @see #getLastStableBuild()
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastSuccessfulBuild() {
        return (RunT) PeepholePermalink.LAST_SUCCESSFUL_BUILD.resolve(this);
    }

    /**
     * Returns the last build that was anything but stable, if any. Otherwise null.
     * @see #getLastSuccessfulBuild
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastUnsuccessfulBuild() {
        return (RunT) PeepholePermalink.LAST_UNSUCCESSFUL_BUILD.resolve(this);
    }

    /**
     * Returns the last unstable build, if any. Otherwise null.
     * @see #getLastSuccessfulBuild
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastUnstableBuild() {
        return (RunT) PeepholePermalink.LAST_UNSTABLE_BUILD.resolve(this);
    }

    /**
     * Returns the last stable build, if any. Otherwise null.
     * @see #getLastSuccessfulBuild
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastStableBuild() {
        return (RunT) PeepholePermalink.LAST_STABLE_BUILD.resolve(this);
    }

    /**
     * Returns the last failed build, if any. Otherwise null.
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastFailedBuild() {
        return (RunT) PeepholePermalink.LAST_FAILED_BUILD.resolve(this);
    }

    /**
     * Returns the last completed build, if any. Otherwise null.
     */
    @Exported
    @QuickSilver
    @CheckForNull
    public RunT getLastCompletedBuild() {
        return (RunT) PeepholePermalink.LAST_COMPLETED_BUILD.resolve(this);
    }

    /**
     * Returns the last {@code numberOfBuilds} builds with a build result ≥ {@code threshold}
     *
     * @return a list with the builds. May be smaller than 'numberOfBuilds' or even empty
     *   if not enough builds satisfying the threshold have been found. Never null.
     */
    public List<RunT> getLastBuildsOverThreshold(int numberOfBuilds, Result threshold) {
        RunT r = getLastBuild();
        if (r == null) {
            return Collections.emptyList();
        }
        return r.getBuildsOverThreshold(numberOfBuilds, threshold);
    }

    /**
     * Returns candidate build for calculating the estimated duration of the current run.
     *
     * Returns the 3 last successful (stable or unstable) builds, if there are any.
     * Failing to find 3 of those, it will return up to 3 last unsuccessful builds.
     *
     * In any case it will not go more than 6 builds into the past to avoid costly build loading.
     * @see LazyBuildMixIn#getEstimatedDurationCandidates
     */
    protected List<RunT> getEstimatedDurationCandidates() {
        List<RunT> candidates = new ArrayList<>(3);
        RunT lastSuccessful = getLastSuccessfulBuild();
        int lastSuccessfulNumber = -1;
        if (lastSuccessful != null) {
            candidates.add(lastSuccessful);
            lastSuccessfulNumber = lastSuccessful.getNumber();
        }

        int i = 0;
        RunT r = getLastBuild();
        List<RunT> fallbackCandidates = new ArrayList<>(3);
        while (r != null && candidates.size() < 3 && i < 6) {
            if (!r.isBuilding() && r.getResult() != null && r.getNumber() != lastSuccessfulNumber) {
                Result result = r.getResult();
                if (result.isBetterOrEqualTo(Result.UNSTABLE)) {
                    candidates.add(r);
                } else if (result.isCompleteBuild()) {
                    fallbackCandidates.add(r);
                }
            }
            i++;
            r = r.getPreviousBuild();
        }

        while (candidates.size() < 3) {
            if (fallbackCandidates.isEmpty())
                break;
            RunT run = fallbackCandidates.removeFirst();
            candidates.add(run);
        }

        return candidates;
    }

    public long getEstimatedDuration() {
        List<RunT> builds = getEstimatedDurationCandidates();

        if (builds.isEmpty())     return -1;

        long totalDuration = 0;
        for (RunT b : builds) {
            totalDuration += b.getDuration();
        }
        if (totalDuration == 0) return -1;

        return Math.round((double) totalDuration / builds.size());
    }

    /**
     * Gets all the {@link Permalink}s defined for this job.
     *
     * @return never null
     */
    @SuppressWarnings("deprecation")
    public PermalinkList getPermalinks() {
        PeepholePermalink.initialized();
        // TODO: shall we cache this?
        PermalinkList permalinks = new PermalinkList(Permalink.BUILTIN);
        for (var action : getActions()) {
            if (action instanceof PermalinkProjectAction ppa) {
                permalinks.addAll(ppa.getPermalinks());
            }
        }
        return permalinks;
    }

    /**
     * RSS feed for changes in this project.
     *
     * @since 2.60
     */
    public void doRssChangelog(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException, ServletException {
        class FeedItem {
            ChangeLogSet.Entry e;
            int idx;

            FeedItem(ChangeLogSet.Entry e, int idx) {
                this.e = e;
                this.idx = idx;
            }

            Run<?, ?> getBuild() {
                return e.getParent().getRun();
            }
        }

        List<FeedItem> entries = new ArrayList<>();
        String scmDisplayName = "";
        if (this instanceof SCMTriggerItem scmItem) {
            List<String> scmNames = new ArrayList<>();
            for (SCM s : scmItem.getSCMs()) {
                scmNames.add(s.getDescriptor().getDisplayName());
            }
            scmDisplayName = " " + String.join(", ", scmNames);
        }

        for (RunT r = getLastBuild(); r != null; r = r.getPreviousBuild()) {
            int idx = 0;
            if (r instanceof RunWithSCM) {
                for (ChangeLogSet<? extends ChangeLogSet.Entry> c : ((RunWithSCM<?, ?>) r).getChangeSets()) {
                    for (ChangeLogSet.Entry e : c) {
                        entries.add(new FeedItem(e, idx++));
                    }
                }
            }
        }
        RSS.forwardToRss(
                getDisplayName() + scmDisplayName + " changes",
                getUrl() + "changes",
                entries, new FeedAdapter<>() {
                    @Override
                    public String getEntryTitle(FeedItem item) {
                        return "#" + item.getBuild().number + ' ' + item.e.getMsg() + " (" + item.e.getAuthor() + ")";
                    }

                    @Override
                    public String getEntryUrl(FeedItem item) {
                        return item.getBuild().getUrl() + "changes#detail" + item.idx;
                    }

                    @Override
                    public String getEntryID(FeedItem item) {
                            return getEntryUrl(item);
                        }

                    @Override
                    public String getEntryDescription(FeedItem item) {
                        StringBuilder buf = new StringBuilder();
                        for (String path : item.e.getAffectedPaths())
                            buf.append(path).append('\n');
                        return buf.toString();
                    }

                    @Override
                    public Calendar getEntryTimestamp(FeedItem item) {
                            return item.getBuild().getTimestamp();
                        }

                    @Override
                    public String getEntryAuthor(FeedItem entry) {
                        return JenkinsLocationConfiguration.get().getAdminAddress();
                    }
                },
                req, rsp);
    }


    /**
     * @since 2.475
     */
    @Override
    public ContextMenu doChildrenContextMenu(StaplerRequest2 request, StaplerResponse2 response) throws Exception {
        if (Util.isOverridden(Job.class, getClass(), "doChildrenContextMenu", StaplerRequest.class, StaplerResponse.class)) {
            return doChildrenContextMenu(StaplerRequest.fromStaplerRequest2(request), StaplerResponse.fromStaplerResponse2(response));
        } else {
            return doChildrenContextMenuImpl(request, response);
        }
    }

    /**
     * @deprecated use {@link #doChildrenContextMenu(StaplerRequest2, StaplerResponse2)}
     */
    @Deprecated
    @StaplerNotDispatchable
    @Override
    public ContextMenu doChildrenContextMenu(StaplerRequest request, StaplerResponse response) throws Exception {
        return doChildrenContextMenuImpl(StaplerRequest.toStaplerRequest2(request), StaplerResponse.toStaplerResponse2(response));
    }

    private ContextMenu doChildrenContextMenuImpl(StaplerRequest2 request, StaplerResponse2 response) {
        // not sure what would be really useful here. This needs more thoughts.
        // for the time being, I'm starting with permalinks
        ContextMenu menu = new ContextMenu();
        for (Permalink p : getPermalinks()) {
            if (p.resolve(this) != null) {
                menu.add(p.getId(), p.getDisplayName());
            }
        }
        return menu;
    }

    /**
     * Used as the color of the status ball for the project.
     */
    @Exported(visibility = 2, name = "color")
    public BallColor getIconColor() {
        RunT lastBuild = getLastBuild();
        while (lastBuild != null && lastBuild.hasntStartedYet())
            lastBuild = lastBuild.getPreviousBuild();

        if (lastBuild != null)
            return lastBuild.getIconColor();
        else
            return BallColor.NOTBUILT;
    }

    /**
     * Get the current health report for a job.
     *
     * @return the health report. Never returns null
     */
    public HealthReport getBuildHealth() {
        List<HealthReport> reports = getBuildHealthReports();
        return reports.isEmpty() ? new HealthReport() : reports.getFirst();
    }

    @Exported(name = "healthReport")
    public List<HealthReport> getBuildHealthReports() {
        List<HealthReport> reports = new ArrayList<>();
        RunT lastBuild = getLastBuild();

        if (lastBuild != null && lastBuild.isBuilding()) {
            // show the previous build's report until the current one is
            // finished building.
            lastBuild = lastBuild.getPreviousBuild();
        }

        // check the cache
        if (cachedBuildHealthReportsBuildNumber != null
                && cachedBuildHealthReports != null
                && lastBuild != null
                && cachedBuildHealthReportsBuildNumber == lastBuild
                        .getNumber()) {
            reports.addAll(cachedBuildHealthReports);
        } else if (lastBuild != null) {
            for (HealthReportingAction healthReportingAction : lastBuild
                    .getActions(HealthReportingAction.class)) {
                final HealthReport report = healthReportingAction
                        .getBuildHealth();
                if (report != null) {
                    if (report.isAggregateReport()) {
                        reports.addAll(report.getAggregatedReports());
                    } else {
                        reports.add(report);
                    }
                }
            }
            final HealthReport report = getBuildStabilityHealthReport();
            if (report != null) {
                if (report.isAggregateReport()) {
                    reports.addAll(report.getAggregatedReports());
                } else {
                    reports.add(report);
                }
            }

            Collections.sort(reports);

            // store the cache
            cachedBuildHealthReportsBuildNumber = lastBuild.getNumber();
            cachedBuildHealthReports = new ArrayList<>(reports);
        }

        return reports;
    }

    @CheckForNull
    private HealthReport getBuildStabilityHealthReport() {
        // we can give a simple view of build health from the last five builds
        int failCount = 0;
        int totalCount = 0;
        RunT i = getLastBuild();
        RunT u = getLastFailedBuild();
        if (i != null && u == null) {
                // no failures, like ever
                return new HealthReport(100, Messages._Job_BuildStability(Messages._Job_NoRecentBuildFailed()));
        }
        if (i != null && u.getNumber() <= i.getNumber()) {
            SortedMap<Integer, ? extends RunT> runs = _getRuns();
            if (runs instanceof RunMap) {
                RunMap<RunT> runMap = (RunMap<RunT>) runs;
                for (int index = i.getNumber(); index > u.getNumber() && totalCount < 5; index--) {
                    if (runMap.runExists(index)) {
                        totalCount++;
                    }
                }
                if (totalCount < 5) {
                    // start loading from the first failure as we counted the rest
                    i = u;
                }
            }
        }
        while (totalCount < 5 && i != null) {
            switch (i.getIconColor()) {
            case BLUE:
            case YELLOW:
                // failCount stays the same
                totalCount++;
                break;
            case RED:
                failCount++;
                totalCount++;
                break;

            default:
                // do nothing as these are inconclusive statuses
                break;
            }
            i = i.getPreviousBuild();
        }
        if (totalCount > 0) {
            int score = (int) ((100.0 * (totalCount - failCount)) / totalCount);

            Localizable description;
            if (failCount == 0) {
                description = Messages._Job_NoRecentBuildFailed();
            } else if (totalCount == failCount) {
                // this should catch the case where totalCount == 1
                // as failCount must be between 0 and totalCount
                // and we can't get here if failCount == 0
                description = Messages._Job_AllRecentBuildFailed();
            } else {
                description = Messages._Job_NOfMFailed(failCount, totalCount);
            }
            return new HealthReport(score, Messages._Job_BuildStability(description));
        }
        return null;
    }

    //
    //
    // actions
    //
    //
    /**
     * Accepts submission from the configuration page.
     */
    @POST
    public synchronized void doConfigSubmit(StaplerRequest2 req,
            StaplerResponse2 rsp) throws IOException, ServletException, FormException {
        checkPermission(CONFIGURE);

        description = req.getParameter("description");

        JSONObject json = req.getSubmittedForm();

        try {
            try (BulkChange bc = new BulkChange(this)) {
                setDisplayName(json.optString("displayNameOrNull"));

                logRotator = null;

                DescribableList<JobProperty<?>, JobPropertyDescriptor> t = new DescribableList<>(NOOP, getAllProperties());
                JSONObject jsonProperties = json.optJSONObject("properties");
                if (jsonProperties != null) {
                  t.rebuild(req, jsonProperties, JobPropertyDescriptor.getPropertyDescriptors(Job.this.getClass()));
                } else {
                  t.clear();
                }
                properties.clear();
                for (JobProperty p : t) {
                    p.setOwner(this);
                    properties.add(p);
                }

                submit(req, rsp);
                bc.commit();
            }
            ItemListener.fireOnUpdated(this);

            final ProjectNamingStrategy namingStrategy = Jenkins.get().getProjectNamingStrategy();
                if (namingStrategy.isForceExistingJobs()) {
                    namingStrategy.checkName(getParent().getFullName(), name);
                }
                FormApply.success(".").generateResponse(req, rsp, null);
        } catch (JSONException e) {
            LOGGER.log(Level.WARNING, "failed to parse " + json, e);
            sendError(e, req, rsp);
        }
    }

    /**
     * Derived class can override this to perform additional config submission
     * work.
     *
     * @since 2.475
     */
    protected void submit(StaplerRequest2 req, StaplerResponse2 rsp)
            throws IOException, ServletException, FormException {
        if (Util.isOverridden(Job.class, getClass(), "submit", StaplerRequest.class, StaplerResponse.class)) {
            try {
                submit(StaplerRequest.fromStaplerRequest2(req), StaplerResponse.fromStaplerResponse2(rsp));
            } catch (javax.servlet.ServletException e) {
                throw ServletExceptionWrapper.toJakartaServletException(e);
            }
        }
    }

    /**
     * @deprecated use {@link #submit(StaplerRequest2, StaplerResponse2)}
     */
    @Deprecated
    protected void submit(StaplerRequest req, StaplerResponse rsp)
            throws IOException, javax.servlet.ServletException, FormException {
    }

    /**
     * Accepts and serves the job description
     */
    public void doDescription(StaplerRequest2 req, StaplerResponse2 rsp)
            throws IOException {
        if (req.getMethod().equals("GET")) {
            //read
            rsp.setContentType("text/plain;charset=UTF-8");
            rsp.getWriter().write(Util.fixNull(this.getDescription()));
            return;
        }
        if (req.getMethod().equals("POST")) {
            checkPermission(CONFIGURE);

            // submission
            if (req.getParameter("description") != null) {
                this.setDescription(req.getParameter("description"));
                rsp.setStatus(SC_NO_CONTENT);
                return;
            }
        }

        // huh?
        rsp.sendError(SC_BAD_REQUEST);
    }

    /**
     * Returns the image that shows the current buildCommand status.
     */
    public void doBuildStatus(StaplerRequest2 req, StaplerResponse2 rsp)
            throws IOException {
        rsp.sendRedirect2(req.getContextPath() + "/images/48x48/" + getBuildStatusUrl());
    }

    public String getBuildStatusUrl() {
        return getIconColor().getImage();
    }

    public String getBuildStatusIconClassName() {
        return getIconColor().getIconClassName();
    }

    private static class ChartLabel implements Comparable<ChartLabel> {
        final Run run;

        ChartLabel(Run r) {
            this.run = r;
        }

        @Override
        public int compareTo(ChartLabel that) {
            return this.run.number - that.run.number;
        }

        @Override
        public boolean equals(Object o) {
            // JENKINS-2682 workaround for Eclipse compilation bug
            // on (c instanceof ChartLabel)
            if (o == null || !ChartLabel.class.isAssignableFrom(o.getClass()))  {
                return false;
            }
            ChartLabel that = (ChartLabel) o;
            return run == that.run;
        }

        public Color getColor() {
            // TODO: consider gradation. See
            // http://www.javadrive.jp/java2d/shape/index9.html
            Result r = run.getResult();
            if (r == Result.FAILURE)
                return ColorPalette.RED;
            else if (r == Result.UNSTABLE)
                return ColorPalette.YELLOW;
            else if (r == Result.ABORTED || r == Result.NOT_BUILT)
                return ColorPalette.DARK_GREY;
            else
                return ColorPalette.BLUE;
        }

        @Override
        public int hashCode() {
            return run.hashCode();
        }

        @Override
        public String toString() {
            String l = run.getDisplayName();
            if (run instanceof Build) {
                String s = ((Build) run).getBuiltOnStr();
                if (s != null)
                    l += ' ' + s;
            }
            return l;
        }
    }

    @SuppressFBWarnings(value = "EQ_DOESNT_OVERRIDE_EQUALS", justification = "category dataset is only relevant for coloring, not equality")
    private static class ChartLabelStackedAreaRenderer2 extends StackedAreaRenderer2 {
        private final CategoryDataset categoryDataset;

        ChartLabelStackedAreaRenderer2(CategoryDataset categoryDataset) {
            this.categoryDataset = categoryDataset;
        }

        @Override
        public Paint getItemPaint(int row, int column) {
            ChartLabel key = (ChartLabel) categoryDataset.getColumnKey(column);
            return key.getColor();
        }

        @Override
        public String generateURL(CategoryDataset dataset, int row, int column) {
            ChartLabel label = (ChartLabel) dataset.getColumnKey(column);
            return String.valueOf(label.run.number);
        }

        @Override
        public String generateToolTip(CategoryDataset dataset, int row, int column) {
            ChartLabel label = (ChartLabel) dataset.getColumnKey(column);
            return label.run.getDisplayName() + " : " + label.run.getDurationString();
        }
    }

    /**
     * Serves a page of {@link #getBuilds()} as JSON for {@code index.jelly}.
     */
    @GET
    @Restricted(NoExternalUse.class)
    public HttpResponse doBuildTimeTrendData(@QueryParameter String olderThan, @QueryParameter String limit) {
        return new BuildTimeTrend().serve(getBuilds(), olderThan, limit);
    }

    public Graph getBuildTimeGraph() {
        return new Graph(getLastBuildTime(), 500, 400) {
            @Override
            protected JFreeChart createGraph() {
                DataSetBuilder<String, ChartLabel> data = new DataSetBuilder<>();
                for (Run r : getNewBuilds()) {
                    if (r.isBuilding())
                        continue;
                    data.add(((double) r.getDuration()) / (1000 * 60), "min",
                            new ChartLabel(r));
                }

                final CategoryDataset dataset = data.build();

                final JFreeChart chart = ChartFactory.createStackedAreaChart(null, // chart
                                                                                    // title
                        null, // unused
                        Messages.Job_minutes(), // range axis label
                        dataset, // data
                        PlotOrientation.VERTICAL, // orientation
                        false, // include legend
                        true, // tooltips
                        false // urls
                        );

                chart.setBackgroundPaint(Color.white);

                final CategoryPlot plot = chart.getCategoryPlot();

                // plot.setAxisOffset(new Spacer(Spacer.ABSOLUTE, 5.0, 5.0, 5.0, 5.0));
                plot.setBackgroundPaint(Color.WHITE);
                plot.setOutlinePaint(null);
                plot.setForegroundAlpha(0.8f);
                plot.setRangeGridlinesVisible(true);
                plot.setRangeGridlinePaint(Color.black);

                CategoryAxis domainAxis = new ShiftedCategoryAxis(null);
                plot.setDomainAxis(domainAxis);
                domainAxis.setCategoryLabelPositions(CategoryLabelPositions.UP_90);
                domainAxis.setLowerMargin(0.0);
                domainAxis.setUpperMargin(0.0);
                domainAxis.setCategoryMargin(0.0);

                final NumberAxis rangeAxis = (NumberAxis) plot.getRangeAxis();
                ChartUtil.adjustChebyshev(dataset, rangeAxis);
                rangeAxis.setStandardTickUnits(NumberAxis.createIntegerTickUnits());

                StackedAreaRenderer ar = new ChartLabelStackedAreaRenderer2(dataset);
                plot.setRenderer(ar);

                // crop extra space around the graph
                plot.setInsets(new RectangleInsets(0, 0, 0, 5.0));

                return chart;
            }
        };
    }

    /**
     * Builds an inline SVG bar chart of recent build durations for {@code buildTimeTrend.jelly}.
     *
     * <p>
     * Each completed build is drawn as a vertical bar whose height is its duration. The bar links
     * to the corresponding run and carries a {@code <title>} tooltip with the build's display name,
     * the agent it ran on, and the duration; the x-axis label is just the build number. Colors
     * reference CSS custom properties so the chart adapts to the active theme (e.g. dark mode), and
     * the {@code viewBox} lets it scale with its container instead of being a fixed-size raster.
     *
     * <p>
     * This is the inline replacement for the JFreeChart PNG produced by {@link #getBuildTimeGraph}
     * (previously embedded as an {@code <img>} with a client-side image map).
     */
    @Restricted(NoExternalUse.class)
    public String getBuildTimeGraphSvg() {
        List<ChartLabel> labels = new ArrayList<>();
        for (Run r : getNewBuilds()) {
            if (r.isBuilding())
                continue;
            labels.add(new ChartLabel(r));
        }
        // getNewBuilds() is newest-first; draw oldest -> newest, left to right.
        Collections.sort(labels);

        // Logical coordinate system rendered at 2:1 scale: the SVG's width attribute is half the
        // viewBox width, so 1 screen px = 2 viewBox units and the chart is 400px tall (800 / 2)
        // via the preserved aspect ratio. The plot (bars) area has a fixed width (plotW); the
        // total viewBox width is the variable left margin plus that fixed plot area, so only a
        // wider y-axis label grows the chart - the plot area itself never changes size.
        final int height = 800;
        final double plotTop = 20;

        int len = labels.size();

        // Reserve only as much room below the axis as the rotated build-number labels need, so the
        // common case of short build numbers gives the plot more height instead of wasting space.
        // The estimate uses the largest (newest, hence most digits) build number at the largest
        // responsive label font (~16 user units); rotated text hangs down by roughly its length.
        // Capped so a pathologically long number cannot shrink the plot to nothing.
        int maxLabelChars = 1 + (len == 0 ? 1 : Integer.toString(labels.get(len - 1).run.getNumber()).length());
        final double plotBottom = height - Math.min(160, 8 + Math.ceil(maxLabelChars * 0.6 * 16) + 6);
        final double plotH = plotBottom - plotTop;

        // y-axis: build duration in minutes. Pick a "nice" step (1, 2 or 5 times a power of ten) so
        // the gridlines land on round numbers, then round the upper bound up to a multiple of it.
        double maxMinutes = 0;
        for (ChartLabel label : labels)
            maxMinutes = Math.max(maxMinutes, label.run.getDuration() / (1000.0 * 60));
        long yStep = niceStep(maxMinutes, 10);
        long yMax = Math.max(yStep, (long) Math.ceil(maxMinutes / yStep) * yStep);

        // Size the left margin to fit the widest y-axis label plus the rotated axis title.
        int widestLabel = 0;
        for (long v = 0; v <= yMax; v += yStep)
            widestLabel = Math.max(widestLabel, Long.toString(v).length());
        double plotLeft = Math.max(48, widestLabel * 6.5 + 56);
        final double plotW = 1202;
        final double width = plotLeft + plotW + 12;
        final double plotRight = plotLeft + plotW;

        StringBuilder buf = new StringBuilder();
        buf.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(svgFmt(width / 2))
           .append("\" viewBox=\"0 0 ").append(svgFmt(width)).append(' ').append(height)
           .append("\" preserveAspectRatio=\"xMidYMid meet\" role=\"img\">");

        // Range gridlines + y-axis tick labels.
        for (long v = 0; v <= yMax; v += yStep) {
            double y = plotBottom - plotH * v / yMax;
            buf.append("<line x1=\"").append(svgFmt(plotLeft)).append("\" y1=\"").append(svgFmt(y))
               .append("\" x2=\"").append(svgFmt(plotRight)).append("\" y2=\"").append(svgFmt(y))
               .append("\" stroke=\"var(--text-color-secondary, grey)\" stroke-opacity=\"0.25\" stroke-width=\"1\"/>");
            buf.append("<text x=\"").append(svgFmt(plotLeft - 6)).append("\" y=\"").append(svgFmt(y + 4))
               .append("\" text-anchor=\"end\" font-size=\"18\">")
               .append(v).append("</text>");
        }

        // Rotated y-axis title (the duration unit).
        double titleX = 26;
        double titleY = plotTop + plotH / 2;
        buf.append("<text tooltip=\"").append(Util.xmlEscape(Messages.Job_durationMinutes())).append("\" x=\"").append(svgFmt(titleX)).append("\" y=\"").append(svgFmt(titleY))
           .append("\" text-anchor=\"middle\" transform=\"rotate(-90 ")
           .append(svgFmt(titleX)).append(' ').append(svgFmt(titleY))
           .append(")\" font-size=\"36\">")
           .append(Util.xmlEscape(Messages.Job_minutes())).append("</text>");

        // Axis lines.
        buf.append("<line x1=\"").append(svgFmt(plotLeft)).append("\" y1=\"").append(svgFmt(plotTop))
           .append("\" x2=\"").append(svgFmt(plotLeft)).append("\" y2=\"").append(svgFmt(plotBottom))
           .append("\" stroke=\"var(--text-color-secondary, grey)\" stroke-width=\"1\"/>");
        buf.append("<line x1=\"").append(svgFmt(plotLeft)).append("\" y1=\"").append(svgFmt(plotBottom))
           .append("\" x2=\"").append(svgFmt(plotRight)).append("\" y2=\"").append(svgFmt(plotBottom))
           .append("\" stroke=\"var(--text-color-secondary, grey)\" stroke-width=\"1\"/>");

        if (len > 0) {
            double slotW = plotW / len;
            double barW = Math.max(1, slotW * 0.8);
            // Show only every n-th build number so the labels do not overlap (e.g. every 4th at the
            // 100-build maximum), mirroring the label thinning the old JFreeChart PNG applied.
            int labelStep = Math.max(1, (int) Math.ceil(len / 25.0));

            for (int i = 0; i < len; i++) {
                ChartLabel label = labels.get(i);
                Run r = label.run;
                double minutes = r.getDuration() / (1000.0 * 60);
                double barH = plotH * minutes / yMax;
                double x = plotLeft + slotW * i + (slotW - barW) / 2;
                double y = plotBottom - barH;

                // Tooltip: the run's display name, the agent it ran on, and the duration. The
                // display name can contain user-provided text, so the whole string is XML-escaped.
                StringBuilder tooltip = new StringBuilder(r.getDisplayName());
                tooltip.append(": ").append(r.getDurationString());
                if (r instanceof AbstractBuild b) {
                    String builtOn = b.getBuiltOnStr();
                    if (builtOn != null && !builtOn.isEmpty())
                        tooltip.append("\nAgent: ").append(builtOn);
                }
                buf.append("<a href=\"../").append(r.getNumber()).append("\" tooltip=\"");
                buf.append(Util.xmlEscape(tooltip.toString()).replace("\"", "&quot;")).append("\">");
                buf.append("<rect x=\"").append(svgFmt(x)).append("\" y=\"").append(svgFmt(y))
                   .append("\" width=\"").append(svgFmt(barW)).append("\" height=\"").append(svgFmt(barH))
                   .append("\" fill=\"").append(cssColor(label.getColor())).append("\"/>");
                buf.append("</a>");

                // x-axis label: the build number (e.g. "#48"), rotated 90° (reading bottom-to-top)
                // so it hangs vertically below the axis instead of overflowing sideways.
                if (i % labelStep == 0) {
                    double lx = x + barW / 2;
                    double ly = plotBottom + 8;
                    buf.append("<text x=\"").append(svgFmt(lx)).append("\" y=\"").append(svgFmt(ly))
                       .append("\" text-anchor=\"end\" dominant-baseline=\"central\" transform=\"rotate(-90 ")
                       .append(svgFmt(lx)).append(' ').append(svgFmt(ly))
                       .append(")\" font-size=\"18\">#")
                       .append(r.getNumber()).append("</text>");
                }
            }
        }

        buf.append("</svg>");
        return buf.toString();
    }

    private static String svgFmt(double d) {
        return String.format(Locale.ROOT, "%.1f", d);
    }

    /**
     * Picks a "nice" axis step: the value of the form 1, 2 or 5 times a power of ten closest to
     * {@code range / targetTicks}, with a floor of 1 so the ticks stay whole numbers.
     */
    private static long niceStep(double range, int targetTicks) {
        double raw = range / targetTicks;
        if (raw <= 1) return 1;
        double pow = Math.pow(10, Math.floor(Math.log10(raw)));
        long best = Math.max(1, Math.round(pow));
        double bestDist = Double.MAX_VALUE;
        for (double mult : new double[] {1, 2, 5, 10}) {
            double candidate = mult * pow;
            double dist = Math.abs(candidate - raw);
            if (dist < bestDist) {
                bestDist = dist;
                best = Math.max(1, Math.round(candidate));
            }
        }
        return best;
    }

    /**
     * Maps a build-result {@link Color} (from {@link ChartLabel#getColor}) to a theme-aware CSS
     * color, so the bars follow the active theme; unknown colors fall back to their literal hex.
     */
    private static String cssColor(Color c) {
        if (ColorPalette.RED.equals(c)) return "var(--error-color, red)";
        if (ColorPalette.YELLOW.equals(c)) return "var(--warning-color, orange)";
        if (ColorPalette.BLUE.equals(c)) return "var(--success-color, green)";
        if (ColorPalette.DARK_GREY.equals(c)) return "var(--text-color-secondary, grey)";
        return String.format(Locale.ROOT, "#%06x", c.getRGB() & 0xFFFFFF);
    }

    private Calendar getLastBuildTime() {
        final RunT lastBuild = getLastBuild();
        if (lastBuild == null) {
            final GregorianCalendar neverBuiltCalendar = new GregorianCalendar();
            neverBuiltCalendar.setTimeInMillis(0);
            return neverBuiltCalendar;
        }
        return lastBuild.getTimestamp();
    }

    /**
     * Renames this job.
     * @deprecated Exists for backwards compatibility, use {@link #doConfirmRename} instead.
     */
    @Deprecated
    @RequirePOST
    public/* not synchronized. see renameTo() */void doDoRename(
            StaplerRequest req, StaplerResponse rsp) throws IOException,
            javax.servlet.ServletException {
        String newName = req.getParameter("newName");
        doConfirmRename(newName).generateResponse(req, rsp, null);
    }

    @Override
    protected void checkRename(String newName) throws Failure {
        if (isBuilding()) {
            throw new Failure(Messages.Job_NoRenameWhileBuilding());
        }
    }

    public void doRssAll(StaplerRequest2 req, StaplerResponse2 rsp)
            throws IOException, ServletException {
        RSS.rss(req, rsp, "Jenkins:" + getDisplayName() + " (all builds)", getUrl(), getBuilds().newBuilds());
    }

    public void doRssFailed(StaplerRequest2 req, StaplerResponse2 rsp)
            throws IOException, ServletException {
        RSS.rss(req, rsp, "Jenkins:" + getDisplayName() + " (failed builds)", getUrl(), getBuilds().failureOnly().newBuilds());
    }

    /**
     * Returns the {@link ACL} for this object.
     * We need to override the identical method in AbstractItem because we won't
     * call getACL(Job) otherwise (single dispatch)
     */
    @Override
    public ACL getACL() {
        return Jenkins.get().getAuthorizationStrategy().getACL(this);
    }

    @Deprecated
    @Restricted(DoNotUse.class)
    public BuildTimelineWidget getTimeline() {
        return new BuildTimelineWidget(getBuilds());
    }

    private static final Pattern ORPHANED_TEMP_BUILD_DIR = Pattern.compile("\\.([1-9][0-9]*)");
    private static final Pattern ORPHANED_TEMP_DELETE_MARKER = Pattern.compile("\\.([1-9][0-9]*)" + Pattern.quote(Run.TEMP_DELETE_MARKER_SUFFIX));
    private static final Object ORPHAN_CLEANUP_LOCK = new Object();
    private static final ConcurrentHashMap<Path, Set<String>> PENDING_ORPHAN_TEMP_ENTRIES = new ConcurrentHashMap<>();
    private static final WeakHashMap<Jenkins, Set<Path>> SCANNED_ORPHAN_BUILD_DIRS = new WeakHashMap<>();
    private static boolean orphanCleanupScheduled;
    private static ScheduledExecutorService orphanCleanupExecutor;
    private static Future<?> lastOrphanCleanupFuture;

    @Restricted(NoExternalUse.class)
    public static boolean markBuildsDirScannedForOrphans(@NonNull Path buildDirPath) {
        Jenkins jenkins = Jenkins.getInstanceOrNull();
        if (jenkins == null) {
            return false;
        }
        Path normalized = buildDirPath.toAbsolutePath().normalize();
        synchronized (ORPHAN_CLEANUP_LOCK) {
            return SCANNED_ORPHAN_BUILD_DIRS
                    .computeIfAbsent(jenkins, k -> ConcurrentHashMap.newKeySet())
                    .add(normalized);
        }
    }

    private static void clearScannedOrphanBuildsDir(@NonNull Path buildDirPath) {
        Jenkins jenkins = Jenkins.getInstanceOrNull();
        if (jenkins == null) {
            return;
        }
        Path normalized = buildDirPath.toAbsolutePath().normalize();
        synchronized (ORPHAN_CLEANUP_LOCK) {
            Set<Path> dirs = SCANNED_ORPHAN_BUILD_DIRS.get(jenkins);
            if (dirs != null) {
                dirs.remove(normalized);
            }
        }
    }

    @Restricted(NoExternalUse.class)
    static void enqueueOrphanedTempEntry(@NonNull Path buildDirPath, @NonNull String fileName) {
        Path normalized = buildDirPath.toAbsolutePath().normalize();
        PENDING_ORPHAN_TEMP_ENTRIES.compute(normalized, (k, existing) -> {
            Set<String> set = existing != null ? existing : ConcurrentHashMap.newKeySet();
            set.add(fileName);
            return set;
        });
    }

    @Restricted(NoExternalUse.class)
    static @CheckForNull Set<String> removePendingOrphanedTempEntries(@NonNull Path buildDirPath) {
        return PENDING_ORPHAN_TEMP_ENTRIES.remove(buildDirPath.toAbsolutePath().normalize());
    }

    @Restricted(NoExternalUse.class)
    public static void recordOrphanedTempEntry(@NonNull Path buildDirPath, @NonNull String fileName) {
        if (fileName.length() < 2 || fileName.charAt(0) != '.') {
            return;
        }
        if (!ORPHANED_TEMP_BUILD_DIR.matcher(fileName).matches()
                && !ORPHANED_TEMP_DELETE_MARKER.matcher(fileName).matches()) {
            return;
        }
        Jenkins jenkins = Jenkins.getInstanceOrNull();
        if (jenkins == null) {
            return;
        }
        enqueueOrphanedTempEntry(buildDirPath, fileName);
        schedulePendingOrphanCleanup();
    }

    private static void schedulePendingOrphanCleanup() {
        ScheduledExecutorService current;
        try {
            current = Timer.get();
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Failed to access Timer for orphaned temporary build directory cleanup; pending entries remain queued", e);
            return;
        }
        ensureOrphanCleanupScheduled(current);
    }

    private static void ensureOrphanCleanupScheduled(@NonNull ScheduledExecutorService current) {
        synchronized (ORPHAN_CLEANUP_LOCK) {
            if (orphanCleanupScheduled
                    && orphanCleanupExecutor == current
                    && !current.isShutdown()
                    && (lastOrphanCleanupFuture == null || !lastOrphanCleanupFuture.isCancelled())) {
                return;
            }
            if (current.isShutdown()) {
                LOGGER.log(Level.FINE, "Timer executor is shut down; deferring orphaned temporary build directory cleanup");
                return;
            }
            orphanCleanupScheduled = true;
            orphanCleanupExecutor = current;
            boolean submitted = false;
            try {
                lastOrphanCleanupFuture = current.submit((Runnable) () -> drainPendingOrphanedTempEntries(current));
                submitted = true;
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Failed to schedule orphaned temporary build directory cleanup; pending entries remain queued for later recovery", e);
            } finally {
                if (!submitted) {
                    orphanCleanupScheduled = false;
                    orphanCleanupExecutor = null;
                    lastOrphanCleanupFuture = null;
                }
            }
        }
    }

    @Restricted(NoExternalUse.class)
    static boolean awaitPendingOrphanedTempCleanup(long timeout, @NonNull TimeUnit unit) throws Exception {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        while (true) {
            ScheduledExecutorService current = Timer.get();
            Future<?> future;
            synchronized (ORPHAN_CLEANUP_LOCK) {
                if (PENDING_ORPHAN_TEMP_ENTRIES.isEmpty() && !orphanCleanupScheduled) {
                    return true;
                }
                if (!orphanCleanupScheduled
                        || orphanCleanupExecutor != current
                        || current.isShutdown()
                        || (lastOrphanCleanupFuture != null && lastOrphanCleanupFuture.isCancelled())) {
                    ensureOrphanCleanupScheduled(current);
                }
                future = lastOrphanCleanupFuture;
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                return false;
            }
            if (future != null) {
                try {
                    future.get(remaining, TimeUnit.NANOSECONDS);
                } catch (CancellationException ignored) {
                    // Re-check pending entries and re-schedule if needed.
                }
            } else {
                long sleepMs = Math.min(10L, Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remaining)));
                Thread.sleep(sleepMs);
            }
        }
    }

    private static void drainPendingOrphanedTempEntries(@NonNull ScheduledExecutorService executor) {
        try {
            while (!executor.isShutdown() && !PENDING_ORPHAN_TEMP_ENTRIES.isEmpty()) {
                for (Path buildDirPath : List.copyOf(PENDING_ORPHAN_TEMP_ENTRIES.keySet())) {
                    if (executor.isShutdown()) {
                        break;
                    }
                    Set<String> candidates = removePendingOrphanedTempEntries(buildDirPath);
                    if (candidates != null && !candidates.isEmpty()) {
                        cleanupOrphanedTempBuildDirs(buildDirPath, candidates);
                    }
                }
            }
        } finally {
            synchronized (ORPHAN_CLEANUP_LOCK) {
                if (orphanCleanupExecutor == executor) {
                    orphanCleanupScheduled = false;
                    orphanCleanupExecutor = null;
                    lastOrphanCleanupFuture = null;
                    if (!executor.isShutdown() && !PENDING_ORPHAN_TEMP_ENTRIES.isEmpty()) {
                        ensureOrphanCleanupScheduled(executor);
                    }
                }
            }
        }
    }

    @Restricted(NoExternalUse.class)
    static void cleanupOrphanedTempBuildDirs(@NonNull Path buildDirPath, @NonNull Set<String> candidates) {
        // Follow a symlink on the configured builds directory itself (matching AbstractLazyLoadRunMap),
        // while keeping no-follow checks on every individual entry below.
        if (!Files.isDirectory(buildDirPath)) {
            return;
        }
        Path normalizedBuildsDir = buildDirPath.toAbsolutePath().normalize();
        List<String> staleMarkers = new ArrayList<>();
        for (String fileName : candidates) {
            Matcher markerMatcher = ORPHANED_TEMP_DELETE_MARKER.matcher(fileName);
            if (markerMatcher.matches()) {
                staleMarkers.add(fileName);
                continue;
            }
            Matcher dirMatcher = ORPHANED_TEMP_BUILD_DIR.matcher(fileName);
            if (!dirMatcher.matches()) {
                continue;
            }
            String buildNumber = dirMatcher.group(1);
            if (!isPositiveInt(buildNumber)) {
                continue;
            }
            int num = Integer.parseInt(buildNumber);
            if (Files.exists(normalizedBuildsDir.resolve(buildNumber), LinkOption.NOFOLLOW_LINKS)) {
                LOGGER.log(Level.FINE, "Preserving temporary build directory .{0} in {1} because build {0} exists", new Object[] {buildNumber, normalizedBuildsDir});
                continue;
            }
            Path entry = normalizedBuildsDir.resolve(fileName);
            if (!normalizedBuildsDir.equals(entry.getParent())) {
                LOGGER.log(Level.WARNING, "Refusing to inspect temporary build directory outside builds directory: {0}", entry);
                continue;
            }
            if (Util.isSymlink(entry) || !Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                LOGGER.log(Level.FINE, "Preserving non-directory or symlinked entry {0}", entry);
                continue;
            }
            Path marker = Run.tempDeleteMarkerFor(entry);
            if (!normalizedBuildsDir.equals(marker.getParent())) {
                LOGGER.log(Level.WARNING, "Refusing to inspect temporary build deletion marker outside builds directory: {0}", marker);
                continue;
            }
            if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
                LOGGER.log(Level.INFO,
                        "Preserving unmarked temporary build directory {0} during startup cleanup "
                                + "(no valid deletion marker {1}); explicit recovery is required if this is an incomplete build deletion",
                        new Object[] {entry, marker});
                continue;
            }
            if (!Run.isValidTempDeleteMarker(marker)) {
                LOGGER.log(Level.WARNING, "Refusing to remove orphaned temporary build directory {0} with invalid marker {1}", new Object[] {entry, marker});
                continue;
            }
            if (Run.hasIncompleteDeletion(normalizedBuildsDir, num)) {
                LOGGER.log(Level.FINE, "Skipping automatic cleanup of {0} because an in-memory build deletion retry is pending", entry);
                continue;
            }
            if (!Run.tryBeginOrphanTempCleanup(entry)) {
                LOGGER.log(Level.FINE, "Skipping automatic cleanup of {0} because a deletion operation is currently active", entry);
                continue;
            }
            try {
                if (Files.exists(normalizedBuildsDir.resolve(buildNumber), LinkOption.NOFOLLOW_LINKS)
                        || Util.isSymlink(entry)
                        || !Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)
                        || !Run.isValidTempDeleteMarker(marker)
                        || Run.hasIncompleteDeletion(normalizedBuildsDir, num)) {
                    LOGGER.log(Level.FINE, "Skipping automatic cleanup of {0} after state changed concurrently", entry);
                    continue;
                }
                PathRemover.newSimpleRemover().forceRemoveRecursive(entry);
                if (!Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
                    Run.deleteDeleteMarker(marker);
                    LOGGER.log(Level.INFO, "Removed orphaned temporary build directory {0}", entry);
                } else {
                    LOGGER.log(Level.WARNING, "Orphaned temporary build directory {0} still exists after cleanup; retaining marker {1}", new Object[] {entry, marker});
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.log(Level.WARNING, "Failed to remove orphaned temporary build directory " + entry, e);
            } finally {
                Run.endOrphanTempCleanup(entry);
            }
        }
        for (String fileName : staleMarkers) {
            Matcher markerMatcher = ORPHANED_TEMP_DELETE_MARKER.matcher(fileName);
            if (markerMatcher.matches()) {
                cleanupOrphanedTempDeleteMarker(normalizedBuildsDir, normalizedBuildsDir.resolve(fileName), markerMatcher.group(1));
            }
        }
    }

    private static void cleanupOrphanedTempDeleteMarker(@NonNull Path normalizedBuildsDir, @NonNull Path marker, @NonNull String buildNumber) {
        if (!isPositiveInt(buildNumber)) {
            return;
        }
        if (!normalizedBuildsDir.equals(marker.getParent())) {
            LOGGER.log(Level.WARNING, "Refusing to remove temporary build deletion marker outside builds directory: {0}", marker);
            return;
        }
        int num = Integer.parseInt(buildNumber);
        if (Files.exists(normalizedBuildsDir.resolve(buildNumber), LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!Run.isValidTempDeleteMarker(marker)) {
            LOGGER.log(Level.WARNING, "Preserving invalid temporary build deletion marker {0}", marker);
            return;
        }
        if (Run.hasIncompleteDeletion(normalizedBuildsDir, num)) {
            LOGGER.log(Level.FINE, "Preserving temporary build deletion marker {0} while an in-memory deletion retry is pending", marker);
            return;
        }
        Path tmpDir = normalizedBuildsDir.resolve('.' + buildNumber);
        if (!Run.tryBeginOrphanTempCleanup(tmpDir)) {
            return;
        }
        try {
            if (!Files.exists(normalizedBuildsDir.resolve(buildNumber), LinkOption.NOFOLLOW_LINKS)
                    && !Files.exists(tmpDir, LinkOption.NOFOLLOW_LINKS)
                    && !Run.hasIncompleteDeletion(normalizedBuildsDir, num)
                    && Run.isValidTempDeleteMarker(marker)) {
                Files.deleteIfExists(marker);
                LOGGER.log(Level.INFO, "Removed stale temporary build deletion marker {0}", marker);
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "Failed to remove stale temporary build deletion marker " + marker, e);
        } finally {
            Run.endOrphanTempCleanup(tmpDir);
        }
    }

    private static boolean isPositiveInt(@NonNull String value) {
        try {
            return Integer.parseInt(value) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static final HexStringConfidentialKey SERVER_COOKIE = new HexStringConfidentialKey(Job.class, "serverCookie", 16);

    @Extension
    public static final class BasicJobDetailFactory extends DetailFactory<Job> {

        @Override
        public Class<Job> type() {
            return Job.class;
        }

        @NonNull @Override public List<? extends Detail> createFor(@NonNull Job target) {
            return Stream.of(new UpstreamProjectsDetail(target), new DownstreamProjectsDetail(target), new ProjectNameDetail(target)).filter(e -> e.getIconClassName() != null).toList();
        }
    }

    /**
     * Retrieves the tabs for a given job
     */
    @Restricted(NoExternalUse.class)
    public List<Tab> getJobTabs() {
        return getActions(Tab.class).stream().filter(e -> e.getIconFileName() != null).toList();
    }

    @Restricted(NoExternalUse.class)
    public final ParametersDefinitionProperty getParametersDefinitionProperty() {
        return getProperty(ParametersDefinitionProperty.class);
    }
}

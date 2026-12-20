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

package jenkins.run;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Functions;
import hudson.model.Action;
import hudson.model.Run;
import java.util.Collection;
import java.util.Set;
import jenkins.model.StandardArtifactManager;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.NewBuildPageUserExperimentalFlag;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Adds {@link ArtifactsTab} to builds that may have artifacts.
 *
 * <p>This runs whenever the tabs of a build are rendered, so it must not contact remote artifact storage.
 * Artifacts kept on the controller by {@link StandardArtifactManager} are checked directly.
 * Any other artifact manager was picked by the build to archive or stash files, so the tab is shown
 * without asking that manager, and the tab says so if it turns out to have nothing.
 */
@Extension(ordinal = Integer.MAX_VALUE - 3)
@Restricted(NoExternalUse.class)
public class ArtifactsTabFactory extends TransientActionFactory<Run> {

    @Override
    public Class<Run> type() {
        return Run.class;
    }

    @Override
    public Class<? extends Action> actionType() {
        return ArtifactsTab.class;
    }

    @NonNull
    @Override
    public Collection<? extends Action> createFor(@NonNull Run target) {
        if (!new NewBuildPageUserExperimentalFlag().getFlagValue()) {
            return Set.of();
        }
        if (Functions.isArtifactsPermissionEnabled() && !target.hasPermission(Run.ARTIFACTS)) {
            return Set.of();
        }
        if (target.getArtifactManager() instanceof StandardArtifactManager && !target.getHasArtifacts()) {
            return Set.of();
        }
        return Set.of(new ArtifactsTab(target));
    }
}

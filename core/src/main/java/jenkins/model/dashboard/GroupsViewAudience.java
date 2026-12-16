/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package jenkins.model.dashboard;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Util;
import hudson.util.FormValidation;
import java.util.List;
import jenkins.model.IdStrategy;
import jenkins.model.Jenkins;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * Pins a view by default for the members of any of some groups, as the security realm reports them.
 */
@Restricted(NoExternalUse.class)
public final class GroupsViewAudience extends ViewAudience {

    private final String groups;

    /**
     * @param groups the names of the groups, one per line, as they can contain commas and spaces
     */
    @DataBoundConstructor
    public GroupsViewAudience(String groups) {
        this.groups = Util.fixNull(groups);
    }

    public @NonNull String getGroups() {
        return groups;
    }

    private static @NonNull List<String> parse(@NonNull String groups) {
        return groups.lines().map(String::trim).filter(group -> !group.isEmpty()).toList();
    }

    @Override
    public boolean includes(@NonNull Authentication authentication) {
        List<String> names = parse(groups);
        IdStrategy strategy = Jenkins.get().getSecurityRealm().getGroupIdStrategy();
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(authority -> authority != null
                        && names.stream().anyMatch(name -> strategy.equals(name, authority)));
    }

    @Extension
    @Symbol("groups")
    public static final class DescriptorImpl extends ViewAudienceDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.GroupsViewAudience_DisplayName();
        }

        public FormValidation doCheckGroups(@QueryParameter String value) {
            return parse(Util.fixNull(value)).isEmpty()
                    ? FormValidation.error(Messages.GroupsViewAudience_NoGroups())
                    : FormValidation.ok();
        }
    }
}

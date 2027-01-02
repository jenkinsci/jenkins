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

package jenkins.security.apitoken;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.PluginManager;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.Run;
import hudson.model.View;
import hudson.security.Permission;
import hudson.security.PermissionGroup;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * The permissions an API token can be limited to, and presets of them.
 * <p>
 * A scoped token gets a permission only if its owner has it and the scope covers it:
 * the scope lists the permission or one that implies it, as in authorization strategies (see {@link ScopedApiTokenAuthentication#permits}).
 * Job/Configure covers Job/ExtendedRead, for example, and Job/Read covers Job/Discover.
 * Overall/Administer, which implies every permission, cannot be listed.
 * The permission IDs are stored with the token when it is created,
 * so a later change to a preset does not widen existing tokens.
 * Presets do not list permissions covered by another one they list.
 */
@Restricted(NoExternalUse.class)
public enum ApiTokenScope {

    /**
     * Read access to jobs, builds, views, agents and system configuration; no changes.
     * It has the read permissions of core for which core redacts secrets from what it shows:
     * Overall/SystemRead, Job/ExtendedRead and Agent/ExtendedRead.
     * Job/Workspace is left out, because files in workspaces can hold secrets written by builds,
     * and so are permissions of plugins, such as Credentials/View.
     */
    READ_ONLY("read-only", () -> List.of(
            Jenkins.READ,
            Jenkins.SYSTEM_READ,
            Item.READ,
            Item.EXTENDED_READ,
            Run.ARTIFACTS,
            View.READ,
            Computer.EXTENDED_READ)),

    /**
     * {@link #READ_ONLY} plus starting and stopping builds.
     */
    READ_BUILD("read-build", () -> List.of(
            Jenkins.READ,
            Jenkins.SYSTEM_READ,
            Item.READ,
            Item.EXTENDED_READ,
            Run.ARTIFACTS,
            View.READ,
            Computer.EXTENDED_READ,
            Item.BUILD,
            Item.CANCEL));

    private final String id;
    private final Supplier<List<Permission>> permissions;

    ApiTokenScope(String id, Supplier<List<Permission>> permissions) {
        this.id = id;
        this.permissions = permissions;
    }

    /**
     * The identifier used in requests, such as {@code read-only}.
     */
    public @NonNull String getId() {
        return id;
    }

    /**
     * The IDs of the permissions this preset allows, sorted.
     * Permissions that are not {@linkplain #isSelectable selectable}, such as a disabled Overall/SystemRead, are left out.
     */
    public @NonNull Set<String> getPermissionIds() {
        return permissions.get().stream().filter(ApiTokenScope::isSelectable).map(Permission::getId)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * Finds a preset by its {@link #getId()}.
     *
     * @return {@code null} if there is no such preset
     */
    public static @CheckForNull ApiTokenScope fromId(@CheckForNull String id) {
        return Arrays.stream(values()).filter(s -> s.id.equals(id)).findFirst().orElse(null);
    }

    /**
     * Whether a permission can be listed in a token scope.
     * Like the matrix authorization strategy, this leaves out disabled permissions, the generic permissions of
     * {@link Permission} itself and the deprecated ones that only stand for Overall/Administer.
     * Overall/Administer is left out too: it implies every permission, so a scope listing it would cover everything;
     * a token with full control does that.
     */
    @SuppressWarnings("deprecation")
    public static boolean isSelectable(@NonNull Permission permission) {
        return permission.getEnabled()
                && permission.group != PermissionGroup.get(Permission.class)
                && permission != Jenkins.ADMINISTER
                && permission != Jenkins.RUN_SCRIPTS
                && permission != PluginManager.UPLOAD_PLUGINS
                && permission != PluginManager.CONFIGURE_UPDATECENTER;
    }

    /**
     * The selectable permission with this ID, among those already registered. Unlike {@link Permission#fromId},
     * this loads no class, so IDs sent in a request cannot run the static initializers of arbitrary classes.
     *
     * @return {@code null} if no registered permission has this ID, or it cannot be listed in a scope
     */
    public static @CheckForNull Permission selectablePermission(@NonNull String id) {
        for (Permission permission : Permission.getAll()) {
            if (permission.getId().equals(id)) {
                return isSelectable(permission) ? permission : null;
            }
        }
        return null;
    }

    /**
     * Whether the permission, or one that implies it through {@link Permission#impliedBy}, matches.
     */
    static boolean isImpliedBy(@NonNull Permission permission, @NonNull Predicate<Permission> matches) {
        for (Permission p = permission; p != null; p = p.impliedBy) {
            if (matches.test(p)) {
                return true;
            }
        }
        return false;
    }
}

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
import hudson.scm.SCM;
import hudson.security.Permission;
import hudson.security.PermissionGroup;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.jvnet.localizer.Localizable;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * The permissions an API token can be limited to, and presets of them.
 * <p>
 * A scoped token gets a permission only if its owner has it and the scope covers it:
 * the scope lists the permission or one that implies it, as in authorization strategies (see {@link ScopedApiTokenAuthentication#permits}).
 * Job/Configure covers Job/ExtendedRead, for example, and Job/Read covers Job/Discover.
 * Overall/Administer, which implies every permission, cannot be listed.
 * The token creation dialog shows under each ticked permission what else it covers,
 * and ticks the permissions a ticked one needs to be of use, such as Overall/Read and Job/Read.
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
    READ_ONLY("read-only", Messages._ApiTokenScope_ReadOnly(), Messages._ApiTokenScope_ReadOnly_Description(), () -> List.of(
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
    READ_BUILD("read-build", Messages._ApiTokenScope_ReadBuild(), Messages._ApiTokenScope_ReadBuild_Description(), () -> List.of(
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
    private final Localizable displayName;
    private final Localizable description;
    private final Supplier<List<Permission>> permissions;

    ApiTokenScope(String id, Localizable displayName, Localizable description, Supplier<List<Permission>> permissions) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.permissions = permissions;
    }

    /**
     * The identifier used in requests, such as {@code read-only}.
     */
    public @NonNull String getId() {
        return id;
    }

    public @NonNull String getDisplayName() {
        return displayName.toString();
    }

    /**
     * What the preset allows and leaves out, for the token creation dialog.
     */
    public @NonNull String getDescription() {
        return description.toString();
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
     * The {@link #getPermissionIds()} separated by spaces, for the token creation dialog.
     */
    public @NonNull String getPermissionIdList() {
        return String.join(" ", getPermissionIds());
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
     * Finds the preset that allows exactly these permissions.
     *
     * @return {@code null} if no preset matches
     */
    public static @CheckForNull ApiTokenScope forPermissionIds(@NonNull Collection<String> permissionIds) {
        Set<String> ids = new TreeSet<>(permissionIds);
        return Arrays.stream(values()).filter(s -> s.getPermissionIds().equals(ids)).findFirst().orElse(null);
    }

    /**
     * A label for a stored scope: the preset name, or a count of permissions when no preset matches.
     *
     * @param permissionIds the scope, or {@code null} for a token with all the permissions of its owner
     */
    public static @NonNull String describe(@CheckForNull Collection<String> permissionIds) {
        if (permissionIds == null) {
            return Messages.ApiTokenScope_FullControl();
        }
        ApiTokenScope preset = forPermissionIds(permissionIds);
        if (preset != null) {
            return preset.getDisplayName();
        }
        if (permissionIds.size() == 1) {
            return Messages.ApiTokenScope_OnePermission();
        }
        return Messages.ApiTokenScope_Custom(permissionIds.size());
    }

    /**
     * The permissions of a stored scope as JSON, for the token details dialog:
     * {@code {"full": true}} for a token with all the permissions of its owner, otherwise
     * {@code {"full": false, "groups": [{"title": "Job", "permissions": [{"name": "Build", "description": "…"}]}]}}
     * with the groups and permissions in the order of the token creation dialog.
     * IDs of permissions that are not defined, such as those of a plugin that is no longer installed,
     * are listed last in a group of their own, with an empty description.
     *
     * @param permissionIds the scope, or {@code null} for a token with all the permissions of its owner
     */
    public static @NonNull String toJson(@CheckForNull Collection<String> permissionIds) {
        JSONObject json = new JSONObject();
        json.put("full", permissionIds == null);
        if (permissionIds == null) {
            return json.toString();
        }
        JSONArray groups = new JSONArray();
        Set<String> ids = new TreeSet<>(permissionIds);
        for (PermissionGroup group : PermissionGroup.getAll()) {
            JSONArray permissions = new JSONArray();
            for (Permission p : group.getPermissions()) {
                if (ids.remove(p.getId())) {
                    permissions.add(permissionJson(p.name, p.description == null ? "" : p.description.toString()));
                }
            }
            if (!permissions.isEmpty()) {
                groups.add(groupJson(group.title.toString(), permissions));
            }
        }
        if (!ids.isEmpty()) {
            JSONArray permissions = new JSONArray();
            ids.forEach(id -> permissions.add(permissionJson(id, "")));
            groups.add(groupJson(Messages.ApiTokenScope_UnknownPermissions(), permissions));
        }
        json.put("groups", groups);
        return json.toString();
    }

    private static JSONObject groupJson(String title, JSONArray permissions) {
        JSONObject group = new JSONObject();
        group.put("title", title);
        group.put("permissions", permissions);
        return group;
    }

    private static JSONObject permissionJson(String name, String description) {
        JSONObject permission = new JSONObject();
        permission.put("name", name);
        permission.put("description", description);
        return permission;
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
     * The permissions a token scope can list, by group, in the order of the matrix authorization strategy.
     */
    public static @NonNull Map<PermissionGroup, List<Permission>> selectablePermissions() {
        Map<PermissionGroup, List<Permission>> result = new LinkedHashMap<>();
        for (PermissionGroup group : PermissionGroup.getAll()) {
            List<Permission> permissions = group.getPermissions().stream().filter(ApiTokenScope::isSelectable).toList();
            if (!permissions.isEmpty()) {
                result.put(group, permissions);
            }
        }
        return result;
    }

    /**
     * The permissions a token needs as well as this one for it to be of use, and that this one does not cover:
     * Overall/Read, and the read permission of the object the permission applies to, such as Job/Read for Job/Build or Run/Delete.
     * Job/Read covers Job/Discover, which URLs of items check before Job/Read.
     * Job/Create and View/Create need no read permission to create at the top level; creating in a folder needs Job/Read on it.
     */
    public static @NonNull List<Permission> requiredFor(@NonNull Permission permission) {
        List<Permission> required = new ArrayList<>();
        if (!isImpliedBy(permission, Jenkins.READ)) {
            required.add(Jenkins.READ);
        }
        boolean onJobs = permission.group == Item.PERMISSIONS || permission.group == Run.PERMISSIONS || permission.group == SCM.PERMISSIONS;
        Permission read = onJobs ? Item.READ : permission.group.find("Read");
        boolean creates = permission == Item.CREATE || permission == View.CREATE;
        if (read != null && read != Jenkins.READ && !creates && isSelectable(read) && !isImpliedBy(permission, read)) {
            required.add(read);
        }
        return required;
    }

    private static boolean isImpliedBy(Permission permission, Permission candidate) {
        return isImpliedBy(permission, p -> p == candidate);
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

    /**
     * The IDs of {@link #requiredFor} separated by spaces, for the token creation dialog.
     */
    public static @NonNull String requiredIdsFor(@NonNull Permission permission) {
        return requiredFor(permission).stream().map(Permission::getId).collect(Collectors.joining(" "));
    }

    /**
     * The other permissions a scope that lists this one covers, directly or through others,
     * such as {@code ExtendedRead} for Job/Configure, for the token creation dialog.
     * Permissions of another group are prefixed with the group, such as {@code Agent/ExtendedRead}.
     * The generic permissions of {@link Permission} itself are left out.
     */
    public static @NonNull String alsoCovers(@NonNull Permission permission) {
        PermissionGroup generic = PermissionGroup.get(Permission.class);
        List<String> covered = new ArrayList<>();
        for (Permission p : Permission.getAll()) {
            if (p != permission && p.group != generic && isImpliedBy(p, permission)) {
                covered.add(p.group == permission.group ? p.name : p.group.title + "/" + p.name);
            }
        }
        return String.join(", ", covered);
    }

    /**
     * The presets, for the token creation dialog.
     */
    public static @NonNull List<ApiTokenScope> all() {
        return Collections.unmodifiableList(Arrays.asList(values()));
    }
}

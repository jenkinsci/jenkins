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
import hudson.model.Item;
import hudson.security.ACL;
import hudson.security.AccessControlled;
import hudson.security.AccessDeniedException3;
import hudson.security.Permission;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

/**
 * Denial of a permission because of the scope of the API token used, when the token's owner has the permission.
 * Its message names the permission the token's scope lacks, rather than saying the user lacks it.
 */
@Restricted(NoExternalUse.class)
public final class ScopedApiTokenAccessDeniedException extends AccessDeniedException3 {

    private static final long serialVersionUID = 1L;

    private ScopedApiTokenAccessDeniedException(@NonNull ScopedApiTokenAuthentication authentication, @NonNull Permission permission) {
        super(authentication, permission, Messages.ScopedApiTokenAccessDeniedException_MissingPermission(displayName(permission)));
    }

    /**
     * The exception for a check the token's scope failed, once the caller has found that the token's owner has the permission.
     */
    public static @NonNull AccessDeniedException of(@NonNull ScopedApiTokenAuthentication scoped, @NonNull Permission permission) {
        return new ScopedApiTokenAccessDeniedException(scoped, enabled(permission));
    }

    /**
     * The exception for a failed check of a permission, if the token's scope is why it failed:
     * the scope does not cover the permission, and the token's owner has it.
     *
     * @param a the authentication that was checked
     * @param acl the ACL that denied the permission
     * @param permission the permission that was checked
     * @return {@code null} if the request is not made with a scoped token, or the scope is not why the check failed
     */
    public static @CheckForNull AccessDeniedException forDenial(@NonNull Authentication a, @NonNull ACL acl, @NonNull Permission permission) {
        if (a instanceof ScopedApiTokenAuthentication scoped && !scoped.permits(permission)
                && scoped.ownerPasses(owner -> acl.hasPermission2(owner, permission))) {
            return new ScopedApiTokenAccessDeniedException(scoped, enabled(permission));
        }
        return null;
    }

    /**
     * The exception for a failed check of any of several permissions, if the token's scope is why it failed:
     * the token's owner has some of the permissions, and the scope covers none of those. It names those the owner has.
     *
     * @return {@code null} if the request is not made with a scoped token, or the scope is not why the check failed
     */
    public static @CheckForNull AccessDeniedException forDenial(@NonNull Authentication a, @NonNull ACL acl, @NonNull Permission... permissions) {
        if (permissions.length == 1) {
            return forDenial(a, acl, permissions[0]);
        }
        if (!(a instanceof ScopedApiTokenAuthentication scoped)) {
            return null;
        }
        List<Permission> held = Arrays.stream(permissions).filter(p -> scoped.ownerPasses(owner -> acl.hasPermission2(owner, p))).toList();
        if (held.isEmpty() || held.stream().anyMatch(scoped::permits)) {
            return null;
        }
        Set<String> names = held.stream().map(p -> displayName(enabled(p))).collect(Collectors.toCollection(LinkedHashSet::new));
        if (names.size() == 1) {
            return new ScopedApiTokenAccessDeniedException(scoped, enabled(held.get(0)));
        }
        return new AccessDeniedException(Messages.ScopedApiTokenAccessDeniedException_MissingPermissions(String.join(", ", names)));
    }

    /**
     * Called where an item is hidden from the current user because they lack Job/Read on it.
     * If the request is made with a scoped token that covers Job/Discover, whose owner can read the item, the scope is why
     * the item cannot be read, so this reports the missing Job/Read. A token without Job/Discover gets the item hidden,
     * as a user without Job/Discover does, so it cannot tell which items exist.
     * An owner with only Job/Discover could not read the item either, so the scope is not blamed.
     *
     * @throws AccessDeniedException if the token's scope is why the item is hidden
     */
    public static void checkItemHiddenByScope(@NonNull AccessControlled item) {
        Authentication a = Jenkins.getAuthentication2();
        if (a instanceof ScopedApiTokenAuthentication scoped && !scoped.permits(Item.READ) && scoped.permits(Item.DISCOVER)
                && scoped.ownerPasses(owner -> item.getACL().hasPermission2(owner, Item.READ))) {
            throw new ScopedApiTokenAccessDeniedException(scoped, Item.READ);
        }
    }

    private static Permission enabled(Permission permission) {
        Permission p = permission;
        while (!p.getEnabled() && p.impliedBy != null) {
            p = p.impliedBy;
        }
        return p;
    }

    private static String displayName(Permission permission) {
        return permission.group.title + "/" + permission.name;
    }
}

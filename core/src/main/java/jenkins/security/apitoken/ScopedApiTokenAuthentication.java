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
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.security.Permission;
import java.io.Serializable;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * The {@link Authentication} of a request made with a scoped API token.
 * <p>
 * It carries the owner's name and authorities, so authorization strategies evaluate it as the owner,
 * and {@link hudson.security.ACL} denies every permission the token's scope does not {@linkplain #permits cover}.
 *
 * @since TODO
 */
public final class ScopedApiTokenAuthentication extends UsernamePasswordAuthenticationToken {

    private static final long serialVersionUID = 1L;

    private final String tokenUuid;
    private final Set<String> permissionIds;

    @Restricted(NoExternalUse.class)
    public ScopedApiTokenAuthentication(Object principal, Collection<? extends GrantedAuthority> authorities,
                                        @NonNull String tokenUuid, @NonNull Collection<String> permissionIds) {
        this(principal, authorities, new TokenCredentials(tokenUuid, Collections.unmodifiableSet(new TreeSet<>(permissionIds))));
    }

    private ScopedApiTokenAuthentication(Object principal, Collection<? extends GrantedAuthority> authorities, TokenCredentials credentials) {
        // the credentials identify the token, so this is never equal to an authentication without the scope
        super(principal, credentials, authorities);
        this.tokenUuid = credentials.tokenUuid();
        this.permissionIds = credentials.permissionIds();
    }

    private record TokenCredentials(String tokenUuid, Set<String> permissionIds) implements Serializable {
        @Override
        public String toString() {
            return "API token " + tokenUuid;
        }
    }

    /**
     * Whether the authentication is of a scoped API token whose scope does not {@linkplain #permits cover} the permission.
     * This is the check {@link hudson.security.ACL} applies; for other authentications it costs an {@code instanceof}.
     */
    @Restricted(NoExternalUse.class)
    public static boolean denies(@NonNull Authentication a, @NonNull Permission permission) {
        return a instanceof ScopedApiTokenAuthentication scoped && !scoped.permits(permission);
    }

    /**
     * Narrows an authentication to the scope of a token.
     *
     * @param base the owner's authentication
     * @param token the token used, or {@code null} for an unscoped token
     * @return {@code base} unchanged when the token is unscoped
     */
    @Restricted(NoExternalUse.class)
    public static @NonNull Authentication narrow(@NonNull Authentication base, @CheckForNull ApiTokenStore.HashedToken token) {
        if (token == null) {
            return base;
        }
        List<String> scope = token.getScope();
        if (scope == null) {
            return base;
        }
        return new ScopedApiTokenAuthentication(base.getPrincipal(), base.getAuthorities(), token.getUuid(), scope);
    }

    /**
     * The UUID of the API token that authenticated the request.
     */
    public @NonNull String getTokenUuid() {
        return tokenUuid;
    }

    /**
     * The IDs of the permissions the token is limited to.
     */
    public @NonNull Set<String> getPermissionIds() {
        return permissionIds;
    }

    /**
     * Whether the scope covers this permission: whether it lists the permission or one that implies it,
     * following {@link Permission#impliedBy} as authorization strategies do.
     * Job/Configure covers Job/ExtendedRead, for example, and Job/Read covers Job/Discover.
     * Overall/Administer, which implies every permission, cannot be listed in a scope.
     */
    public boolean permits(@NonNull Permission permission) {
        return ApiTokenScope.isImpliedBy(permission, p -> permissionIds.contains(p.getId()));
    }

    /**
     * The authentication of the token's owner without the scope. {@link hudson.security.ACL} asks with it whether the owner
     * has a permission the scope covers, and denials use it to tell whether the scope is why a check failed.
     * Never use it in place of this authentication, which would drop the scope.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull Authentication getOwnerAuthentication() {
        Authentication owner = this.owner;
        if (owner == null) {
            owner = new UsernamePasswordAuthenticationToken(getPrincipal(), "", getAuthorities());
            this.owner = owner;
        }
        return owner;
    }

    private transient volatile Authentication owner;

    /**
     * Whether the token's owner passes a check, made with {@linkplain #getOwnerAuthentication the owner's authentication}
     * as the current one too, since some ACLs look at the current authentication rather than the one they are given:
     * the default ACL of a view lists the view's jobs the current user can read, for example.
     */
    @Restricted(NoExternalUse.class)
    public boolean ownerPasses(@NonNull Predicate<Authentication> check) {
        Authentication owner = getOwnerAuthentication();
        try (ACLContext ignored = ACL.as2(owner)) {
            return check.test(owner);
        }
    }
}

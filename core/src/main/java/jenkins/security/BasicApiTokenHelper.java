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

package jenkins.security;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.User;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import jenkins.model.GlobalConfiguration;
import jenkins.security.apitoken.ApiTokenPropertyConfiguration;
import jenkins.security.apitoken.ApiTokenStore;
import jenkins.security.apitoken.ScopedApiTokenAuthentication;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

@Restricted(NoExternalUse.class)
public class BasicApiTokenHelper {
    /**
     * Finds the user whose API token this is.
     * Scoped tokens are not accepted here, because the caller would not apply their scope;
     * use {@link #authenticate(String, String)} to accept them.
     */
    public static @CheckForNull User isConnectingUsingApiToken(String username, String tokenValue) {
        TokenMatch match = findMatchingToken(username, tokenValue);
        if (match == null || match.isScoped()) {
            return null;
        }
        match.recordUse();
        return match.user();
    }

    /**
     * Authenticates with an API token, applying its scope.
     *
     * @return {@code null} if the token does not match
     * @throws UsernameNotFoundException if the token matched but the user cannot be impersonated
     */
    public static @CheckForNull AuthenticatedToken authenticate(String username, String tokenValue) throws UsernameNotFoundException {
        TokenMatch match = findMatchingToken(username, tokenValue);
        if (match == null) {
            return null;
        }
        match.recordUse();
        UserDetails userDetails = match.user().getUserDetailsForImpersonation2();
        Authentication auth = ScopedApiTokenAuthentication.narrow(match.user().impersonate(userDetails), match.token());
        return new AuthenticatedToken(userDetails, auth);
    }

    private static @CheckForNull TokenMatch findMatchingToken(String username, String tokenValue) {
        User user = User.getById(username, false);
        if (user == null) {
            ApiTokenPropertyConfiguration apiTokenConfiguration = GlobalConfiguration.all().getInstance(ApiTokenPropertyConfiguration.class);
            if (apiTokenConfiguration.isTokenGenerationOnCreationEnabled()) {
                String generatedTokenOnCreation = Util.getDigestOf(ApiTokenProperty.API_KEY_SEED.mac(username));
                boolean areTokenEqual = MessageDigest.isEqual(
                        generatedTokenOnCreation.getBytes(StandardCharsets.US_ASCII),
                        tokenValue.getBytes(StandardCharsets.US_ASCII)
                );
                if (areTokenEqual) {
                    // directly return the user freshly created
                    // and no need to check its token as the generated token
                    // will be the same as the one we checked just above
                    return new TokenMatch(User.getById(username, true), null, null);
                }
            }
        } else {
            ApiTokenProperty t = user.getProperty(ApiTokenProperty.class);
            if (t != null) {
                ApiTokenStore.HashedToken token = t.findMatchingToken(tokenValue);
                if (token != null) {
                    return new TokenMatch(user, t, token);
                }
            }
        }

        return null;
    }

    private record TokenMatch(@NonNull User user, @CheckForNull ApiTokenProperty property, @CheckForNull ApiTokenStore.HashedToken token) {
        boolean isScoped() {
            return token != null && token.getScope() != null;
        }

        void recordUse() {
            if (property != null && token != null) {
                property.recordUse(token);
            }
        }
    }

    /**
     * The result of {@link #authenticate(String, String)}.
     *
     * @param userDetails the details of the token's owner
     * @param authentication the authentication to use for the request, narrowed to the token's scope
     */
    public record AuthenticatedToken(@NonNull UserDetails userDetails, @NonNull Authentication authentication) {}
}

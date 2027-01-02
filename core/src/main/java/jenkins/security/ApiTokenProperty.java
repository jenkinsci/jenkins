/*
 * The MIT License
 *
 * Copyright (c) 2011, CloudBees, Inc.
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
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.Extension;
import hudson.Functions;
import hudson.Util;
import hudson.model.Descriptor.FormException;
import hudson.model.User;
import hudson.model.UserProperty;
import hudson.model.UserPropertyDescriptor;
import hudson.model.userproperty.UserPropertyCategory;
import hudson.security.ACL;
import hudson.security.Permission;
import hudson.security.PermissionGroup;
import hudson.util.HttpResponses;
import hudson.util.Secret;
import java.io.IOException;
import java.security.SecureRandom;
import java.text.DateFormat;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import jenkins.management.Badge;
import jenkins.model.Jenkins;
import jenkins.security.apitoken.ApiTokenPropertyConfiguration;
import jenkins.security.apitoken.ApiTokenScope;
import jenkins.security.apitoken.ApiTokenStats;
import jenkins.security.apitoken.ApiTokenStore;
import jenkins.security.apitoken.ScopedApiTokenAuthentication;
import jenkins.security.apitoken.TokenUuidAndPlainValue;
import jenkins.security.stapler.StaplerNotDispatchable;
import jenkins.util.SystemProperties;
import net.jcip.annotations.Immutable;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * Remembers the API token for this user, that can be used like a password to login.
 *
 *
 * @author Kohsuke Kawaguchi
 * @see ApiTokenFilter
 * @since 1.426
 */
public class ApiTokenProperty extends UserProperty {
    private static final Logger LOGGER = Logger.getLogger(ApiTokenProperty.class.getName());

    /**
     * If enabled, the users with {@link Jenkins#ADMINISTER} permissions can view legacy tokens for
     * other users.<p>
     * Disabled by default due to the security reasons.<p>
     * If enabled, it restores the original Jenkins behavior (SECURITY-200).
     *
     * @since 1.638
     */
    private static /* not final */ boolean SHOW_LEGACY_TOKEN_TO_ADMINS =
            SystemProperties.getBoolean(ApiTokenProperty.class.getName() + ".showTokenToAdmins");

    /**
     * If enabled, the users with {@link Jenkins#ADMINISTER} permissions can generate new tokens for
     * other users. Normally a user can only generate tokens for himself.<p>
     * Take care that only the creator of a token will have the plain value as it's only stored as an hash in the system.<p>
     * Disabled by default due to the security reasons.
     * It's the version of {@link #SHOW_LEGACY_TOKEN_TO_ADMINS} for the new API Token system (SECURITY-200).
     *
     * @since 2.129
     */
    private static /* not final */ boolean ADMIN_CAN_GENERATE_NEW_TOKENS =
            SystemProperties.getBoolean(ApiTokenProperty.class.getName() + ".adminCanGenerateNewTokens");

    private volatile Secret apiToken;
    private ApiTokenStore tokenStore;

    /**
     * Store the usage information of the different token for this user
     * The save operation can be toggled by using {@link ApiTokenPropertyConfiguration#setUsageStatisticsEnabled(boolean)}
     * The information are stored in a separate file to avoid problem with some configuration synchronization tools
     */
    private transient ApiTokenStats tokenStats;

    @DataBoundConstructor
    public ApiTokenProperty() {
    }

    @Override
    protected void setUser(User u) {
        super.setUser(u);

        if (this.tokenStore == null) {
            this.tokenStore = new ApiTokenStore();
        }
        if (this.tokenStats == null) {
            this.tokenStats = ApiTokenStats.load(user);
        }
        if (this.apiToken != null) {
            this.tokenStore.regenerateTokenFromLegacyIfRequired(this.apiToken);
        }
    }

    /**
     * We don't let the external code set the API token,
     * but for the initial value of the token we need to compute the seed by ourselves.
     */
    /*package*/ ApiTokenProperty(@CheckForNull String seed) {
        if (seed != null) {
            apiToken = Secret.fromString(seed);
        }
    }

    /**
     * Gets the API token.
     * The method performs security checks since 1.638. Only the current user and SYSTEM may see it.
     * Users with {@link Jenkins#ADMINISTER} may be allowed to do it using {@link #SHOW_LEGACY_TOKEN_TO_ADMINS}.
     *
     * @return API Token. Never null, but may be {@link Messages#ApiTokenProperty_ChangeToken_TokenIsHidden()}
     *         if the user has no appropriate permissions.
     * @since 1.426, and since 1.638 the method performs security checks
     */
    @NonNull
    public String getApiToken() {
        LOGGER.log(Level.FINE, "Deprecated usage of getApiToken");
        if (LOGGER.isLoggable(Level.FINER)) {
            LOGGER.log(Level.FINER, "Deprecated usage of getApiToken (trace)", new Exception());
        }
        return hasPermissionToSeeToken()
                ? getApiTokenInsecure()
                : Messages.ApiTokenProperty_ChangeToken_TokenIsHidden();
    }

    /**
     * Determine if the legacy token is still present
     */
    @Restricted(NoExternalUse.class)
    public boolean hasLegacyToken() {
        return apiToken != null;
    }

    @NonNull
    @Restricted(NoExternalUse.class)
    /*package*/ String getApiTokenInsecure() {
        if (apiToken == null) {
            return Messages.ApiTokenProperty_NoLegacyToken();
        }

        String p = apiToken.getPlainText();
        if (p.equals(Util.getDigestOf(Jenkins.get().getSecretKey() + ":" + user.getId()))) {
            // if the current token is the initial value created by pre SECURITY-49 Jenkins, we can't use that.
            // force using the newer value
            apiToken = Secret.fromString(p = API_KEY_SEED.mac(user.getId()));
        }
        return Util.getDigestOf(p);
    }

    /**
     * Whether the given value is one of this user's API tokens with all the permissions of the user.
     * Scoped tokens do not match, because callers of this method would not apply their scope.
     */
    public boolean matchesPassword(String token) {
        ApiTokenStore.HashedToken matchingToken = findMatchingToken(token);
        if (matchingToken == null || matchingToken.getScope() != null) {
            return false;
        }
        recordUse(matchingToken);
        return true;
    }

    /**
     * Finds the token with the given value, scoped or not, without recording its use.
     *
     * @return {@code null} if no token matches
     * @see #recordUse
     */
    @Restricted(NoExternalUse.class)
    public @CheckForNull ApiTokenStore.HashedToken findMatchingToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        return tokenStore.findMatchingToken(token);
    }

    /**
     * Records the use of a token found by {@link #findMatchingToken}, once it is accepted.
     */
    @Restricted(NoExternalUse.class)
    public void recordUse(@NonNull ApiTokenStore.HashedToken token) {
        tokenStats.updateUsageForId(token.getUuid());
    }

    /**
     * Only for legacy token
     */
    private boolean hasPermissionToSeeToken() {
        // Administrators can do whatever they want
        return canCurrentUserControlObject(SHOW_LEGACY_TOKEN_TO_ADMINS, user);
    }

    private static boolean canCurrentUserControlObject(boolean trustAdmins, User propertyOwner) {
        if (trustAdmins && Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
            return true;
        }

        User current = User.current();
        if (current == null) { // Anonymous
            return false;
        }

        // a scoped token must not be able to see or create tokens of its owner, which could have a wider scope
        if (Jenkins.getAuthentication2() instanceof ScopedApiTokenAuthentication) {
            return false;
        }

        // SYSTEM user is always eligible to see tokens
        if (Jenkins.getAuthentication2().equals(ACL.SYSTEM2)) {
            return true;
        }

        return User.idStrategy().equals(propertyOwner.getId(), current.getId());
    }

    // only for Jelly
    @Restricted(NoExternalUse.class)
    public Collection<TokenInfoAndStats> getTokenList() {
        return tokenStore.getTokenListSortedByName()
                .stream()
                .map(token -> {
                    ApiTokenStats.SingleTokenStats stats = tokenStats.findTokenStatsById(token.getUuid());
                    return new TokenInfoAndStats(token, stats);
                })
                .collect(Collectors.toList());
    }

    // only for Jelly
    @Immutable
    @Restricted(NoExternalUse.class)
    public static class TokenInfoAndStats {
        public final String uuid;
        public final String name;
        public final Date creationDate;
        public final long numDaysCreation;
        public final boolean isLegacy;

        public final int useCounter;
        public final Date lastUseDate;
        public final long numDaysUse;
        public final String expirationDate;
        public final boolean expired;
        public final boolean aboutToExpire;
        /**
         * Label of the token's scope, such as {@code Full control} or {@code 7 permissions}.
         */
        public final String scope;
        /**
         * Whether the token has all the permissions of its owner.
         */
        public final boolean fullControl;
        /**
         * The permissions of the token's scope as JSON, for the token details dialog: see {@link ApiTokenScope#toJson}.
         */
        public final String scopeJson;

        public TokenInfoAndStats(@NonNull ApiTokenStore.HashedToken token, @NonNull ApiTokenStats.SingleTokenStats stats) {
            this.uuid = token.getUuid();
            this.name = token.getName();
            this.creationDate = token.getCreationDate();
            this.numDaysCreation = token.getNumDaysCreation();
            this.isLegacy = token.isLegacy();
            this.expired = token.isExpired();
            this.aboutToExpire = token.isAboutToExpire();
            List<String> tokenScope = token.getScope();
            this.scope = ApiTokenScope.describe(tokenScope);
            this.fullControl = tokenScope == null;
            this.scopeJson = ApiTokenScope.toJson(tokenScope);

            LocalDate expirationDate = token.getExpirationDate();
            if (expirationDate == null) {
                this.expirationDate = "never";
            } else {
                this.expirationDate = expirationDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
                        .withLocale(Functions.getCurrentLocale()));
            }

            this.useCounter = stats.getUseCounter();
            this.lastUseDate = stats.getLastUseDate();
            this.numDaysUse = stats.getNumDaysUse();
        }

        public String createdDaysAgo() {
            LocalDate c = creationDate.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
            LocalDate now = LocalDate.now(ZoneId.systemDefault());
            Period period = Period.between(c, now);
            if (period.getYears() > 1) {
                return Messages.ApiTokenProperty_createdYearsAgo(period.getYears());
            }
            if (period.getYears() == 1) {
                return Messages.ApiTokenProperty_createdAYearAgo();
            }
            if (period.getMonths() > 1) {
                return Messages.ApiTokenProperty_createdMonthsAgo(period.getMonths());
            }
            if (period.getMonths() == 1) {
                return Messages.ApiTokenProperty_createdAMonthAgo();
            }
            if (period.getDays() > 14) {
                return Messages.ApiTokenProperty_createdWeeksAgo(period.getDays() / 7);
            }
            if (period.getDays() >= 7) {
                return Messages.ApiTokenProperty_createdAWeekAgo();
            }
            if (period.getDays() == 0) {
                return Messages.ApiTokenProperty_createdToday();
            }
            if (period.getDays() == 1) {
                return Messages.ApiTokenProperty_createdYesterday();
            }
            return Messages.ApiTokenProperty_createdDaysAgo(period.getDays());
        }

        public String lastUsedDaysAgo() {
            LocalDate lu = lastUseDate.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
            LocalDate now = LocalDate.now(ZoneId.systemDefault());
            Period period = Period.between(lu, now);
            if (period.getYears() > 1) {
                return Messages.ApiTokenProperty_lastUsedYearsAgo(period.getYears());
            }
            if (period.getYears() == 1) {
                return Messages.ApiTokenProperty_lastUsedAYearAgo();
            }
            if (period.getMonths() > 1) {
                return Messages.ApiTokenProperty_lastUsedMonthsAgo(period.getMonths());
            }
            if (period.getMonths() == 1) {
                return Messages.ApiTokenProperty_lastUsedAMonthAgo();
            }
            if (period.getDays() > 14) {
                return Messages.ApiTokenProperty_lastUsedWeeksAgo(period.getDays() / 7);
            }
            if (period.getDays() >= 7) {
                return Messages.ApiTokenProperty_lastUsedAWeekAgo();
            }
            if (period.getDays() == 0) {
                return Messages.ApiTokenProperty_lastUsedToday();
            }
            if (period.getDays() == 1) {
                return Messages.ApiTokenProperty_lastUsedYesterday();
            }
            return Messages.ApiTokenProperty_lastUsedDaysAgo(period.getDays());
        }
    }

    /**
     * Allow user to rename tokens
     */
    @Override
    public UserProperty reconfigure(StaplerRequest2 req, @CheckForNull JSONObject form) throws FormException {
        if (form == null) {
            return this;
        }

        Object tokenStoreData = form.get("tokenStore");
        Map<String, JSONObject> tokenStoreTypedData = convertToTokenMap(tokenStoreData);
        this.tokenStore.reconfigure(tokenStoreTypedData);
        return this;
    }

    private Map<String, JSONObject> convertToTokenMap(Object tokenStoreData) {
        switch (tokenStoreData) {
            case null -> {
                // in case there are no token
                return Collections.emptyMap();
            }
            case JSONObject singleTokenData -> {
                // in case there is only one token
                Map<String, JSONObject> result = new HashMap<>();
                addJSONTokenIntoMap(result, singleTokenData);
                return result;
            }
            case JSONArray tokenArray -> {
                // in case there are multiple tokens
                Map<String, JSONObject> result = new HashMap<>();
                for (int i = 0; i < tokenArray.size(); i++) {
                    JSONObject tokenData = tokenArray.getJSONObject(i);
                    addJSONTokenIntoMap(result, tokenData);
                }
                return result;
            }
            default -> {
                throw HttpResponses.error(400, "Unexpected class received for the token store information");
            }
        }
    }

    private void addJSONTokenIntoMap(Map<String, JSONObject> tokenMap, JSONObject tokenData) {
        String uuid = tokenData.getString("tokenUuid");
        tokenMap.put(uuid, tokenData);
    }

    /**
     * Only usable if the user still has the legacy API token.
     * @deprecated Each token can be revoked now and new tokens can be requested without altering existing ones.
     */
    @Deprecated
    public void changeApiToken() throws IOException {
        // just to keep the same level of security
        user.checkPermission(Jenkins.ADMINISTER);

        LOGGER.log(Level.FINE, "Deprecated usage of changeApiToken");

        ApiTokenStore.HashedToken existingLegacyToken = tokenStore.getLegacyToken();
        _changeApiToken();
        tokenStore.regenerateTokenFromLegacy(apiToken);

        if (existingLegacyToken != null) {
            tokenStats.removeId(existingLegacyToken.getUuid());
        }
        user.save();
    }

    @Deprecated
    private void _changeApiToken() {
        byte[] random = new byte[16];   // 16x8=128bit worth of randomness, since we use md5 digest as the API token
        RANDOM.nextBytes(random);
        apiToken = Secret.fromString(Util.toHexString(random));
    }

    /**
     * Does not revoke the token stored in the store
     */
    @Restricted(NoExternalUse.class)
    public void deleteApiToken() {
        this.apiToken = null;
    }

    @Restricted(NoExternalUse.class)
    public ApiTokenStore getTokenStore() {
        return tokenStore;
    }

    @Restricted(NoExternalUse.class)
    public ApiTokenStats getTokenStats() {
        return tokenStats;
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public @NonNull String addFixedNewToken(@NonNull String name, @NonNull String tokenPlainValue) throws IOException {
        return addFixedNewToken(name, tokenPlainValue, null);
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public @NonNull String addFixedNewToken(@NonNull String name, @NonNull String tokenPlainValue, @Nullable LocalDate expirationDate) throws IOException {
        String tokenUuid = this.tokenStore.addFixedNewToken(name, tokenPlainValue, expirationDate);
        user.save();
        return tokenUuid;
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public @NonNull TokenUuidAndPlainValue generateNewToken(@NonNull String name) throws IOException {
        return generateNewToken(name, null);
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public @NonNull TokenUuidAndPlainValue generateNewToken(@NonNull String name, @Nullable LocalDate expirationDate) throws IOException {
        return generateNewToken(name, expirationDate, null);
    }

    /**
     * Generates a token limited to some permissions.
     *
     * @param scope the IDs of the permissions the token is limited to, or {@code null} for a token
     *              with all the permissions of the user
     * @since TODO
     */
    // essentially meant for scripting
    @Restricted(Beta.class)
    public @NonNull TokenUuidAndPlainValue generateNewToken(@NonNull String name, @Nullable LocalDate expirationDate,
                                                            @Nullable Collection<String> scope) throws IOException {
        TokenUuidAndPlainValue tokenUuidAndPlainValue = tokenStore.generateNewToken(name, expirationDate, scope);
        user.save();
        return tokenUuidAndPlainValue;
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public void revokeAllTokens() throws IOException {
        tokenStats.removeAll();
        tokenStore.revokeAllTokens();
        user.save();
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public void revokeAllTokensExceptOne(@NonNull String tokenUuid) throws IOException {
        tokenStats.removeAllExcept(tokenUuid);
        tokenStore.revokeAllTokensExcept(tokenUuid);
        user.save();
    }

    // essentially meant for scripting
    @Restricted(Beta.class)
    public void revokeToken(@NonNull String tokenUuid) throws IOException {
        ApiTokenStore.HashedToken revoked = tokenStore.revokeToken(tokenUuid);
        if (revoked != null) {
            if (revoked.isLegacy()) {
                // if the user revoked the API Token, we can delete it
                apiToken = null;
            }
            tokenStats.removeId(revoked.getUuid());
            user.save();
        }
    }

    @Extension
    @Symbol("apiToken")
    public static final class DescriptorImpl extends UserPropertyDescriptor {
        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.ApiTokenProperty_DisplayName();
        }

        @Restricted(NoExternalUse.class) // Jelly use
        public String getNoLegacyToken() {
            return Messages.ApiTokenProperty_NoLegacyToken();
        }

        /**
         * New approach:
         * API Token are generated only when a user request a new one. The value is randomly generated
         * without any link to the user and only displayed to him the first time.
         * We only store the hash for future comparisons.
         *
         * Legacy approach:
         * When we are creating a default {@link ApiTokenProperty} for User,
         * we need to make sure it yields the same value for the same user,
         * because there's no guarantee that the property is saved.
         *
         * But we also need to make sure that an attacker won't be able to guess
         * the initial API token value. So we take the seed by hashing the secret + user ID.
         */
        @Override
        public ApiTokenProperty newInstance(User user) {
            if (!ApiTokenPropertyConfiguration.get().isTokenGenerationOnCreationEnabled()) {
                return forceNewInstance(user, false);
            }

            return forceNewInstance(user, true);
        }

        private ApiTokenProperty forceNewInstance(User user, boolean withLegacyToken) {
            if (withLegacyToken) {
                return new ApiTokenProperty(API_KEY_SEED.mac(user.getId()));
            } else {
                return new ApiTokenProperty(null);
            }
        }

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public boolean isStatisticsEnabled() {
            return ApiTokenPropertyConfiguration.get().isUsageStatisticsEnabled();
        }

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public boolean mustDisplayLegacyApiToken(User propertyOwner) {
            ApiTokenProperty property = propertyOwner.getProperty(ApiTokenProperty.class);
            if (property != null && property.apiToken != null) {
                return true;
            }
            return ApiTokenPropertyConfiguration.get().isCreationOfLegacyTokenEnabled();
        }

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public boolean hasCurrentUserRightToGenerateNewToken(User propertyOwner) {
            return canCurrentUserControlObject(ADMIN_CAN_GENERATE_NEW_TOKENS, propertyOwner);
        }

        /**
         * @deprecated use {@link #doGenerateNewToken(User, String, String, String, String)} instead
         */
        @Deprecated
        @RequirePOST
        public HttpResponse doChangeToken(@AncestorInPath User u, StaplerResponse rsp) throws IOException {
            // you are the user or you have ADMINISTER permission
            u.checkPermission(Jenkins.ADMINISTER);

            LOGGER.log(Level.FINE, "Deprecated action /changeToken used, consider using /generateNewToken instead");

            if (!mustDisplayLegacyApiToken(u)) {
                // user does not have legacy token and the capability to create one without an existing one is disabled
                return HttpResponses.html(Messages.ApiTokenProperty_ChangeToken_CapabilityNotAllowed());
            }

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                p = forceNewInstance(u, true);
                p.setUser(u);
                u.addProperty(p);
            } else {
                // even if the user does not have legacy token, this method let some legacy system to regenerate one
                p.changeApiToken();
            }

            rsp.setHeader("X-Jenkins-ValidateButton-Callback", "{\"callback\":\"changeTokenCallback\",\"arguments\":[\"" + p.getApiTokenInsecure() + "\"]}");
            return HttpResponses.html(p.hasPermissionToSeeToken()
                    ? Messages.ApiTokenProperty_ChangeToken_Success()
                    : Messages.ApiTokenProperty_ChangeToken_SuccessHidden());
        }

        /**
         * Generates a token with all the permissions of the user.
         *
         * @see #doGenerateNewToken(User, String, String, String, String)
         */
        @StaplerNotDispatchable
        public HttpResponse doGenerateNewToken(User u, String newTokenName, String tokenExpiration, String expirationDuration) throws IOException {
            return doGenerateNewToken(u, newTokenName, tokenExpiration, expirationDuration, null);
        }

        /**
         * Generates a token.
         *
         * @param scope {@code full} or no value for a token with all the permissions of the user,
         *              {@code selected} for one limited to the permission IDs given as {@code permission} parameters,
         *              or the ID of a preset, such as {@code read-only}
         * @since TODO
         */
        @RequirePOST
        public HttpResponse doGenerateNewToken(@AncestorInPath User u, @QueryParameter String newTokenName,
                                               @QueryParameter String tokenExpiration, @QueryParameter String expirationDuration,
                                               @QueryParameter String scope) throws IOException {
            if (!hasCurrentUserRightToGenerateNewToken(u)) {
                return HttpResponses.forbidden();
            }

            Set<String> scopePermissions = null;
            if (SELECTED_SCOPE.equals(scope)) {
                String[] permissionIds = Stapler.getCurrentRequest2().getParameterValues("permission");
                if (permissionIds == null || permissionIds.length == 0) {
                    return HttpResponses.errorJSON(Messages.ApiTokenProperty_emptyScope());
                }
                scopePermissions = new TreeSet<>();
                for (String permissionId : permissionIds) {
                    if (ApiTokenScope.selectablePermission(permissionId) == null) {
                        return HttpResponses.errorJSON(Messages.ApiTokenProperty_unknownPermission(permissionId));
                    }
                    scopePermissions.add(permissionId);
                }
            } else if (scope != null && !scope.isBlank() && !scope.equals(FULL_SCOPE)) {
                ApiTokenScope preset = ApiTokenScope.fromId(scope);
                if (preset == null) {
                    return HttpResponses.errorJSON(Messages.ApiTokenProperty_unknownScope(scope));
                }
                scopePermissions = preset.getPermissionIds();
            }

            final String tokenName;
            if (newTokenName == null || newTokenName.isBlank()) {
                tokenName = Messages.Token_Created_on(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTime.now()));
            } else {
                tokenName = newTokenName;
            }

            LocalDate expirationDate = getExpirationDate(tokenExpiration, expirationDuration);

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                p = forceNewInstance(u, false);
                u.addProperty(p);
            }

            String expirationDateString = "never";
            if (expirationDate != null) {
                expirationDateString = expirationDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
                        .withLocale(Functions.getCurrentLocale()));
            }

            Map<String, Object> data = new HashMap<>();
            if (expirationDate != null && LocalDate.now().isAfter(expirationDate)) {
                return HttpResponses.errorJSON(Messages.ApiTokenProperty_expirationInPast());
            }

            TokenUuidAndPlainValue tokenUuidAndPlainValue = p.generateNewToken(tokenName, expirationDate, scopePermissions);

            data.put("tokenUuid", tokenUuidAndPlainValue.tokenUuid);
            data.put("tokenName", tokenName);
            data.put("tokenValue", tokenUuidAndPlainValue.plainValue);
            data.put("expirationDate", expirationDateString);
            data.put("aboutToExpire", tokenUuidAndPlainValue.aboutToExpire);
            data.put("scope", ApiTokenScope.describe(scopePermissions));
            data.put("fullControl", scopePermissions == null);
            data.put("scopeJson", ApiTokenScope.toJson(scopePermissions));
            data.put("creationDate", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, Functions.getCurrentLocale())
                    .format(new Date()));
            return HttpResponses.okJSON(data);
        }

        /**
         * The value of the {@code scope} parameter of {@link #doGenerateNewToken} for a token with all the permissions
         * of its owner. A request without a {@code scope} parameter gets such a token too.
         */
        static final String FULL_SCOPE = "full";

        /**
         * The value of the {@code scope} parameter of {@link #doGenerateNewToken} for a token limited to the permissions
         * given as {@code permission} parameters, one permission ID each.
         * Any other value is the {@linkplain ApiTokenScope#getId ID of a preset}.
         */
        static final String SELECTED_SCOPE = "selected";

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public List<ApiTokenScope> getScopes() {
            return ApiTokenScope.all();
        }

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public Map<PermissionGroup, List<Permission>> getSelectablePermissions() {
            return ApiTokenScope.selectablePermissions();
        }

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public String requiredPermissionIds(Permission permission) {
            return ApiTokenScope.requiredIdsFor(permission);
        }

        // for Jelly view
        @Restricted(NoExternalUse.class)
        public String alsoCoveredPermissions(Permission permission) {
            return ApiTokenScope.alsoCovers(permission);
        }

        private LocalDate getExpirationDate(String tokenExpiration, String expirationDuration) {
            if (expirationDuration == null) {
                expirationDuration = "";
            }
            expirationDuration = expirationDuration.trim();

            return switch (expirationDuration) {
                case "", "never" -> {
                    yield null;
                }
                case "custom" -> {
                    yield LocalDate.parse(tokenExpiration);
                }
                default -> {
                    LocalDate now = LocalDate.now();
                    int days = Integer.parseInt(expirationDuration);
                    yield now.plusDays(days);
                }
            };

        }

        /**
         * This method is dangerous and should not be used without caution.
         * The token passed here could have been tracked by different network system during its trip.
         * It is recommended to revoke this token after the generation of a new one.
         */
        @RequirePOST
        @Restricted(NoExternalUse.class)
        public HttpResponse doAddFixedToken(@AncestorInPath User u,
                                            @QueryParameter String newTokenName,
                                            @QueryParameter String newTokenPlainValue,
                                            @QueryParameter String tokenExpiration,
                                            @QueryParameter String expirationDuration) throws IOException {
            if (!hasCurrentUserRightToGenerateNewToken(u)) {
                return HttpResponses.forbidden();
            }

            final String tokenName;
            if (newTokenName == null || newTokenName.isBlank()) {
                tokenName = String.format("Token created on %s", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTime.now()));
            } else {
                tokenName = newTokenName;
            }

            LocalDate expirationDate = getExpirationDate(tokenExpiration, expirationDuration);

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                p = forceNewInstance(u, false);
                u.addProperty(p);
            }

            String tokenUuid = p.tokenStore.addFixedNewToken(tokenName, newTokenPlainValue, expirationDate);
            u.save();

            Map<String, String> data = new HashMap<>();
            data.put("tokenUuid", tokenUuid);
            data.put("tokenName", tokenName);
            return HttpResponses.okJSON(data);
        }

        @RequirePOST
        public HttpResponse doRename(@AncestorInPath User u,
                                     @QueryParameter String tokenUuid, @QueryParameter String newName) throws IOException {
            // only current user + administrator can rename token
            u.checkPermission(Jenkins.ADMINISTER);

            if (newName == null || newName.isBlank()) {
                return HttpResponses.errorJSON("The name cannot be empty");
            }
            if (tokenUuid == null || tokenUuid.isBlank()) {
                // using the web UI this should not occur
                return HttpResponses.errorJSON("The tokenUuid cannot be empty");
            }

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                return HttpResponses.errorJSON("The user does not have any ApiToken yet, try generating one before.");
            }

            boolean renameOk = p.tokenStore.renameToken(tokenUuid, newName);
            if (!renameOk) {
                // that could potentially happen if the token is removed from another page
                // between your page loaded and your action
                return HttpResponses.errorJSON("No token found, try refreshing the page");
            }

            u.save();

            return HttpResponses.okJSON();
        }

        @RequirePOST
        public HttpResponse doRevoke(@AncestorInPath User u,
                                     @QueryParameter String tokenUuid) throws IOException {
            // only current user + administrator can revoke token
            u.checkPermission(Jenkins.ADMINISTER);

            if (tokenUuid == null || tokenUuid.isBlank()) {
                // using the web UI this should not occur
                return HttpResponses.errorWithoutStack(400, "The tokenUuid cannot be empty");
            }

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                return HttpResponses.errorWithoutStack(400, "The user does not have any ApiToken yet, try generating one before.");
            }

            p.revokeToken(tokenUuid);

            return HttpResponses.ok();
        }

        @RequirePOST
        @Restricted(NoExternalUse.class)
        public HttpResponse doRevokeAll(@AncestorInPath User u) throws IOException {
            // only current user + administrator can revoke token
            u.checkPermission(Jenkins.ADMINISTER);

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                return HttpResponses.errorWithoutStack(400, "The user does not have any ApiToken yet, try generating one before.");
            }

            p.revokeAllTokens();

            return HttpResponses.ok();
        }

        @RequirePOST
        @Restricted(NoExternalUse.class)
        public HttpResponse doRevokeAllExcept(@AncestorInPath User u,
                                              @QueryParameter String tokenUuid) throws IOException {
            // only current user + administrator can revoke token
            u.checkPermission(Jenkins.ADMINISTER);

            if (tokenUuid == null || tokenUuid.isBlank()) {
                // using the web UI this should not occur
                return HttpResponses.errorWithoutStack(400, "The tokenUuid cannot be empty");
            }

            ApiTokenProperty p = u.getProperty(ApiTokenProperty.class);
            if (p == null) {
                return HttpResponses.errorWithoutStack(400, "The user does not have any ApiToken yet, try generating one before.");
            }

            p.revokeAllTokensExceptOne(tokenUuid);

            return HttpResponses.ok();
        }

        @Override
        public @NonNull UserPropertyCategory getUserPropertyCategory() {
            return UserPropertyCategory.get(UserPropertyCategory.Security.class);
        }
    }

    /**
     * @deprecated Only used for legacy API Token generation and change. After that token is revoked, it will be useless.
     */
    @Deprecated
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * We don't want an API key that's too long, so cut the length to 16 (which produces 32-letter MAC code in hexdump)
     * @deprecated only used for the migration of previous data
     */
    @Deprecated
    @Restricted(NoExternalUse.class)
    public static final HMACConfidentialKey API_KEY_SEED = new HMACConfidentialKey(ApiTokenProperty.class, "seed", 16);

    @Restricted(NoExternalUse.class)
    public Badge getBadge() {
        long expiringTokenCount = getTokenList().stream().filter(t -> t.aboutToExpire && !t.expired).count();
        long expiredTokenCount = getTokenList().stream().filter(t -> t.expired).count();
        StringBuilder tooltip = new StringBuilder();
        if (expiringTokenCount > 0) {
            tooltip.append(Messages.ApiTokenProperty_aboutToExpireTokens(expiringTokenCount));
        }
        if (expiredTokenCount > 0) {
            if (expiringTokenCount > 0) {
                tooltip.append("\n");
            }
            tooltip.append(Messages.ApiTokenProperty_expiredTokens(expiredTokenCount));
        }
        if (expiredTokenCount + expiringTokenCount > 0) {
            return new Badge(Long.toString(expiringTokenCount + expiredTokenCount), tooltip.toString(), Badge.Severity.WARNING);
        } else {
            return null;
        }
    }
}

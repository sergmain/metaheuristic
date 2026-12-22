/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package ai.metaheuristic.ai;

import ai.metaheuristic.ai.dispatcher.data.KbData;
import ai.metaheuristic.ai.dispatcher.license.LicenseType;
import ai.metaheuristic.ai.exceptions.GlobalConfigurationException;
import ai.metaheuristic.ai.utils.EnvProperty;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.yaml.function.FunctionConfigYaml;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.system.SystemProcessLauncher;
import ai.metaheuristic.commons.utils.SecUtils;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import org.apache.commons.lang3.SystemUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.ConfigurationPropertiesBinding;
import org.springframework.boot.context.properties.DeprecatedConfigurationProperty;
import org.springframework.boot.convert.DataSizeUnit;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.boot.convert.PeriodUnit;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.util.unit.DataUnit;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.UserPrincipal;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static ai.metaheuristic.ai.Enums.ApiKeySourceDefinedBy.none;
import static ai.metaheuristic.ai.MetaheuristicStatus.APP_UUID;

@ConfigurationProperties("mh")
@Getter
@Setter
@Slf4j
public class Globals implements EnvironmentAware {

    // Error code prefix: 01.264. (unique to this class).


    public static final String METAHEURISTIC_PROJECT = "Metaheuristic project";

    @Component
    @ConfigurationPropertiesBinding
    public static class PublicKeyConverter implements Converter<String, PublicKey> {

        @Override
        public @Nullable PublicKey convert(String from) {
            if (S.b(from)) {
                return null;
            }
            return SecUtils.getPublicKey(from);
        }
    }

    @Component
    @ConfigurationPropertiesBinding
    public static class AssetModeConverter implements Converter<String, EnumsApi.DispatcherAssetMode> {
        @Override
        public EnumsApi.DispatcherAssetMode convert(String from) {
            try {
                return EnumsApi.DispatcherAssetMode.valueOf(from);
            } catch (Throwable th) {
                throw new GlobalConfigurationException("Wrong value of assertMode, must be one of "+ Arrays.toString(EnumsApi.DispatcherAssetMode.values()) + ", " +
                        "actual value: " + from);
            }
        }
    }

    @Getter
    @Setter
    public static class Asset {
        public EnumsApi.DispatcherAssetMode mode = EnumsApi.DispatcherAssetMode.local;

        @Nullable
        public String sourceUrl;

        @Nullable
        public String username;

        @Nullable
        public String password;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration syncTimeout = ConstsApi.SECONDS_120;

        public Duration getSyncTimeout() {
            return syncTimeout.toSeconds() >= 60 && syncTimeout.toSeconds() <= 3600 ? syncTimeout : ConstsApi.SECONDS_120;
        }
    }


    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class KbPath {
        public String evals;
        public String data;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Git implements KbData.KbGit {
        public String repo;
        public String branch;
        public String commit;
        public List<KbPath> kbPaths = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class KbFile {
        public String url;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Kb {
        public String code;
        public String type;
        public boolean disabled = false;
        public Git git;
        public KbFile file;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Max {
        public int consoleOutputLines = 1000;

        // in unicode units. i.e. String.length()
        public int promptLength = 4096;
        public int errorsPerPart = 1;
        // has effect only with a local executor of requests
        public int errorsPerEvaluation = 5;
        public int promptsPerPart = 10000;
    }

    @Getter
    @Setter
    public static class RowsLimit {
        public int defaultLimit = 20;
        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.global-variable-table-rows-limit'), 5, 100, 20) }")
        public int globalVariableTable = 20;

        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.experiment-table-rows-limit'), 5, 30, 10) }")
        public int experiment = 10;

        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.experiment-result-table-rows-limit'), 5, 100, 20) }")
        public int experimentResult = 20;

        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.source-code-table-rows-limit'), 5, 50, 25) }")
        public int sourceCode = 25;

        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.exec-context-table-rows-limit'), 5, 50, 20) }")
        public int execContext = 20;

        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.processor-table-rows-limit'), 5, 100, 50) }")
        public int processor = 50;

        //        @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).minMax( environment.getProperty('mh.dispatcher.account-table-rows-limit'), 5, 100, 20) }")
        public int account = 20;
    }

    @Setter
    public static class DispatcherTimeout {

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration gc = Duration.ofSeconds(3600);

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration artifactCleaner = ConstsApi.SECONDS_60;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration updateBatchStatuses = Duration.ofSeconds(5);

        /**
         * Signal Bus — how often the TTL sweeper runs.
         * See docs/mh/signal-bus-01-architecture.md §7.3.
         */
        @DurationUnit(ChronoUnit.SECONDS)
        public Duration signalBusSweep = ConstsApi.SECONDS_60;

        /**
         * Signal Bus — TTL for entries in the snapshot.
         * An entry whose createdAt is older than this is swept.
         * createdAt resets on every overwrite, so a live source stays alive indefinitely.
         */
        @DurationUnit(ChronoUnit.HOURS)
        public Duration signalBusTtl = Duration.ofHours(24);

        /**
         * period of time after which a virtually deleted batch will be deleted from db
         */
        @DurationUnit(ChronoUnit.DAYS)
        public Duration batchDeletion = ConstsApi.DAYS_14;

        public Duration getBatchDeletion() {
            return batchDeletion.toSeconds() >= 7 && batchDeletion.toSeconds() <= 180 ? batchDeletion : ConstsApi.DAYS_14;
        }

        public Duration getArtifactCleaner() {
            return artifactCleaner.toSeconds() >= 60 && artifactCleaner.toSeconds() <=600 ? artifactCleaner : ConstsApi.SECONDS_300;
        }

        public Duration getGc() {
            return gc.toSeconds() >= 600 && gc.toSeconds() <= 3600*24*7 ? gc : ConstsApi.SECONDS_3600;
        }

        public Duration getUpdateBatchStatuses() {
            return updateBatchStatuses.toSeconds() >= 5 && updateBatchStatuses.toSeconds() <=60 ? updateBatchStatuses : ConstsApi.SECONDS_23;
        }

        public void setGc(Duration gc) {
            this.gc = gc;
        }

        public void setArtifactCleaner(Duration artifactCleaner) {
            this.artifactCleaner = artifactCleaner;
        }

        public void setUpdateBatchStatuses(Duration updateBatchStatuses) {
            this.updateBatchStatuses = updateBatchStatuses;
        }

        public void setBatchDeletion(Duration batchDeletion) {
            this.batchDeletion = batchDeletion;
        }

        public Duration getSignalBusSweep() {
            return signalBusSweep.toSeconds() >= 5 && signalBusSweep.toSeconds() <= 600 ? signalBusSweep : ConstsApi.SECONDS_60;
        }

        public Duration getSignalBusTtl() {
            // clamp between 1 hour and 7 days — below 1h starves the UI, above 7d bloats memory
            long h = signalBusTtl.toHours();
            return h >= 1 && h <= 24*7 ? signalBusTtl : Duration.ofHours(24);
        }

        public void setSignalBusSweep(Duration signalBusSweep) {
            this.signalBusSweep = signalBusSweep;
        }

        public void setSignalBusTtl(Duration signalBusTtl) {
            this.signalBusTtl = signalBusTtl;
        }
    }

    @Getter
    @Setter
    public static class Trusted {
        @Nullable
        public String[] gitRepo = new String[]{"https://github.com/sergmain/metaheuristic-assets"};
        public boolean dispatcher = true;
    }

    @Getter
    @Setter
    public static class Function {
        public Enums.FunctionSecurityCheck securityCheck = Enums.FunctionSecurityCheck.skip_trusted;
        public final Trusted trusted = new Trusted();
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Key {
        public String code;
        public PublicKey publicKey;
    }

    @Getter
    @Setter
    public static class PublicKeyStore {
        public Key[] key = new Key[0];
    }

    /**
     * Trust anchors, grouped by WHAT they verify. Kept apart from {@link PublicKeyStore} on purpose:
     * that one holds FUNCTION-signature keys, which a customer legitimately chooses because they are
     * deciding whose code to run. A licence key answers a different question, and sharing one array
     * would let a 'code' collision silently promote one kind of anchor into the other.
     */
    @Getter
    @Setter
    public static class KeyStore {
        public LicenseKey license = new LicenseKey();
    }

    @Getter
    @Setter
    public static class LicenseKey {
        /**
         * Base64 X.509 EC P-256 public half of the vendor licence signing key, matched against the
         * JWS 'kid'. Configurable rather than compiled in: desktop piracy is not the risk this
         * product defends against - the business value is S3 compliance mode, which cannot be
         * forged because it needs a real Object Lock bucket in a real AWS account. Making the key a
         * property costs little there and buys rotation without a binary release.
         */
        @Nullable
        public String publicKey;

        /**
         * {@code mh.key-store.license.ml-dsa-public-key}: Base64 X.509 ML-DSA-87 public half of the post-quantum
         * licence signing key, kid {@code mh-lm-2}. Independent of {@link #publicKey}: licences signed under the
         * EC key keep verifying with it, unchanged, whether or not this one is set.
         */
        @Nullable
        public String mlDsaPublicKey;
    }

    /**
     * Analyzer rules declared by whoever runs this dispatcher, applying across every Function.
     *
     * <p>❗ The reason this exists at all: a Function's own rules ship inside a SIGNED bundle, so adding
     * or correcting one means re-issuing and redeploying that bundle. Rules declared here need no
     * signature and no redeploy.
     *
     * <p>❗ These may use {@code global} and {@code company} scope, which a Function descriptor may NOT
     * — `FunctionAnalyzerUtils.checkScopeAllowedInDescriptor` rejects those precisely because they are
     * operator-only, and it must never be applied to this list.
     *
     * <p>⚠️ Dispatcher rules and a Function's own rules are CONCATENATED, not merged. Both apply, and
     * nothing is discarded: two rules that both open a block on the same key resolve on the block
     * itself, where `resolveDeadline` already keeps the longer deadline.
     */
    @Getter
    @Setter
    public static class ExecutionGate {
        public List<FunctionConfigYaml.Analyzer> analyzers = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Vault {
        public BootUnlock bootUnlock = new BootUnlock();
    }

    /**
     * Auto-unlock of the management company's Key Vault at Dispatcher start.
     *
     * <p>Two halves kept apart on purpose: {@code encryptedPassphrase} sits in application.properties and is
     * the Vault passphrase AES-GCM-encrypted with the KEK (key-encryption key); the KEK itself sits in the OS
     * environment variable named by {@code kekEnv}. Either half alone opens nothing.
     *
     * <p>A blank {@code encryptedPassphrase} means not configured: the Vault stays locked after a restart,
     * exactly as before. The value is produced by the Dispatcher itself, from the Key Vault page of the
     * management company, so it is encrypted with the same KEK that decrypts it.
     *
     * <p>⚠️ Superseded in part: the Key Vault page now writes the encrypted passphrase to
     * {@code ${mh.home}/vault-boot-unlock.txt}, and that file is read at start. {@code encryptedPassphrase}
     * is only a fallback, used when the file is absent; {@code kekEnv} is unchanged.
     */
    @Getter
    @Setter
    public static class BootUnlock {
        /** Name of the OS environment variable holding the KEK: Base64 of 32 random bytes (AES-256). */
        public String kekEnv = "MH_VAULT_KEK";

        /** Base64 of [12-byte IV || ciphertext || 16-byte tag], AAD bound to the company. */
        @Nullable
        public String encryptedPassphrase;
    }

    @Getter
    @Setter
    public static class Dispatcher {
        public Asset asset = new Asset();
        public RowsLimit rowsLimit = new RowsLimit();
        public DispatcherTimeout timeout = new DispatcherTimeout();
        public ExecutionGate executionGate = new ExecutionGate();
        public Vault vault = new Vault();

        @PeriodUnit(ChronoUnit.DAYS)
        public Period keepEventsInDb = ConstsApi.DAYS_90;

        @Nullable
        private Boolean functionSignatureRequired = true;

        public boolean enabled = false;

        @Nullable
        public String masterUsername;

        @Nullable
        public String masterPassword;

        @Nullable
        private PublicKey publicKey;

        public String defaultResultFileExtension = CommonConsts.BIN_EXT;

        public int maxTriesAfterError = 3;

        // max number of internal-function Tasks executed concurrently across the whole dispatcher
        public int internalFunctionMaxConcurrency = 20;

        @DataSizeUnit(DataUnit.MEGABYTES)
        public DataSize chunkSize = DataSize.ofMegabytes(10);

        public Period getKeepEventsInDb() {
            return keepEventsInDb.getDays() >= 7 && keepEventsInDb.getDays() <= ConstsApi.DAYS_IN_YEARS_3.getDays() ? keepEventsInDb : ConstsApi.DAYS_90;
        }

        public void setMaxTriesAfterError(int maxTriesAfterError) {
            this.maxTriesAfterError = EnvProperty.minMax(maxTriesAfterError, 0, 10);
        }

        public void setInternalFunctionMaxConcurrency(int internalFunctionMaxConcurrency) {
            this.internalFunctionMaxConcurrency = EnvProperty.minMax(internalFunctionMaxConcurrency, 1, 1000);
        }

        @DeprecatedConfigurationProperty(replacement = "mh.publicKeyStore")
        @Deprecated
        @Nullable
        public PublicKey getPublicKey() {
            return publicKey;
        }

        public void setPublicKey(@Nullable PublicKey publicKey) {
            this.publicKey = publicKey;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.function-security")
        @Deprecated
        @Nullable
        public Boolean isFunctionSignatureRequired() {
            return functionSignatureRequired;
        }

        public void setFunctionSignatureRequired(boolean functionSignatureRequired) {
            this.functionSignatureRequired = functionSignatureRequired;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.global-variable-table")
        @Deprecated
        public int getGlobalVariableRowsLimit() {
            return rowsLimit.globalVariableTable;
        }

        public void setExperimentRowsLimit(int experimentRowsLimit) {
            this.rowsLimit.experiment = experimentRowsLimit;
        }

        public void setExperimentResultRowsLimit(int experimentResultRowsLimit) {
            this.rowsLimit.experimentResult = experimentResultRowsLimit;
        }

        public void setSourceCodeRowsLimit(int sourceCodeRowsLimit) {
            this.rowsLimit.sourceCode = sourceCodeRowsLimit;
        }

        public void setExecContextRowsLimit(int execContextRowsLimit) {
            this.rowsLimit.execContext = execContextRowsLimit;
        }

        public void setProcessorRowsLimit(int processorRowsLimit) {
            this.rowsLimit.processor = processorRowsLimit;
        }

        public void setAccountRowsLimit(int accountRowsLimit) {
            this.rowsLimit.account = accountRowsLimit;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.experiment")
        @Deprecated
        public int getExperimentRowsLimit() {
            return rowsLimit.experiment;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.experiment-result")
        @Deprecated
        public int getExperimentResultRowsLimit() {
            return rowsLimit.experimentResult;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.source-code")
        @Deprecated
        public int getSourceCodeRowsLimit() {
            return rowsLimit.sourceCode;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.exec-context")
        @Deprecated
        public int getExecContextRowsLimit() {
            return rowsLimit.execContext;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.processor")
        @Deprecated
        public int getProcessorRowsLimit() {
            return rowsLimit.processor;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.dispatcher.rows-limit.account")
        @Deprecated
        public int getAccountRowsLimit() {
            return rowsLimit.account;
        }
    }

    @Getter
    @Setter
    public static class ProcessorTimeout {
        @DurationUnit(ChronoUnit.SECONDS)
        public Duration requestDispatcher = ConstsApi.SECONDS_6;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration taskAssigner = ConstsApi.SECONDS_5;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration taskProcessor = ConstsApi.SECONDS_9;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration downloadFunction = ConstsApi.SECONDS_11;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration prepareFunctionForDownloading = ConstsApi.SECONDS_31;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration downloadResource = ConstsApi.SECONDS_3;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration uploadResultResource = ConstsApi.SECONDS_3;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration dispatcherContextInfo = ConstsApi.SECONDS_19;

        @DurationUnit(ChronoUnit.SECONDS)
        public Duration artifactCleaner = ConstsApi.SECONDS_29;

        public Duration getRequestDispatcher() {
            return requestDispatcher.toSeconds() >= 6 && requestDispatcher.toSeconds() <= 30 ? requestDispatcher : ConstsApi.SECONDS_10;
        }

        public Duration getTaskAssigner() {
            return taskAssigner.toSeconds() >= 3 && taskAssigner.toSeconds() <= 20 ? taskAssigner : ConstsApi.SECONDS_5;
        }

        public Duration getTaskProcessor() {
            return taskProcessor.toSeconds() >= 3 && taskProcessor.toSeconds() <= 20 ? taskProcessor : ConstsApi.SECONDS_9;
        }

        public Duration getDownloadFunction() {
            return downloadFunction.toSeconds() >= 3 && downloadFunction.toSeconds() <= 20 ? downloadFunction : ConstsApi.SECONDS_11;
        }

        public Duration getPrepareFunctionForDownloading() {
            return prepareFunctionForDownloading.toSeconds() >= 20 && prepareFunctionForDownloading.toSeconds() <= 60 ? prepareFunctionForDownloading : ConstsApi.SECONDS_31;
        }

        public Duration getDownloadResource() {
            return downloadResource.toSeconds() >= 3 && downloadResource.toSeconds() <= 20 ? downloadResource : ConstsApi.SECONDS_3;
        }

        public Duration getUploadResultResource() {
            return uploadResultResource.toSeconds() >= 3 && uploadResultResource.toSeconds() <= 20 ? uploadResultResource : ConstsApi.SECONDS_3;
        }

        public Duration getDispatcherContextInfo() {
            return dispatcherContextInfo.toSeconds() >= 10 && dispatcherContextInfo.toSeconds() <= 60 ? dispatcherContextInfo : ConstsApi.SECONDS_19;
        }

        public Duration getArtifactCleaner() {
            return artifactCleaner.toSeconds() >= 10 && artifactCleaner.toSeconds() <= 60 ? artifactCleaner : ConstsApi.SECONDS_29;
        }

        @DeprecatedConfigurationProperty(replacement = "mh.processor.timeout.dispatcher-context-info")
        @Deprecated
        public Duration getGetDispatcherContextInfo() {
            return getDispatcherContextInfo();
        }

        @DeprecatedConfigurationProperty(replacement = "mh.processor.timeout.dispatcher-context-info")
        @Deprecated
        public void setGetDispatcherContextInfo(Duration getDispatcherContextInfo) {
            this.dispatcherContextInfo = getDispatcherContextInfo;
        }

    }

    @Getter
    @Setter
    public static class Processor {
        public ProcessorTimeout timeout = new ProcessorTimeout();

        public boolean enabled = false;

        @Nullable
        public Path defaultDispatcherYamlFile = null;

        /**
         * plan 081: a location - classpath:..., file:..., or a file path without a prefix
         */
        @Nullable
        public String defaultEnvYamlFile = null;

        public int taskConsoleOutputMaxLines = 1000;

        public void setTaskConsoleOutputMaxLines(int taskConsoleOutputMaxLines) {
            this.taskConsoleOutputMaxLines = EnvProperty.minMax( taskConsoleOutputMaxLines, 1000, 100000);
        }

        public int initCoreNumber = 1;
    }

    @Getter
    @Setter
    public static class Mhbp {
        public final Max max = new Max();
        public @Nullable Kb[] kb;
        public Enums.ApiKeySourceDefinedBy apiKeySource = none;
        @Nullable
        public String[] envTokens;
    }

    public static class Standalone {
        public boolean active = false;
    }

    public static class State {
        public boolean shutdownInProgress = false;
        public boolean awaitingForProcessor = true;
    }

    @Getter
    @Setter
    public static class Security {
        public boolean sslRequired = true;
        public boolean dynamicFunctionSecurity = false;

    }

    /**
     * {@code mh.license.*}. The AWS keys of the design's Appendix C are deliberately absent:
     * Scenario A is implemented but unwired, so binding config for it would advertise a backend
     * that cannot be selected.
     *
     * <p>NOTE there is no property for the license verification public key, and there never will
     * be. It is a compiled-in constant precisely so a customer cannot swap it without rebuilding
     * MH; a config binding would hand away the entire point of signing.
     */
    @Getter
    @Setter
    public static class License {

        /** Declared backend. Must agree with the active profile ({@code internal-lm} / {@code aws-lm}). */
        public LicenseType type = LicenseType.INTERNAL;

        /**
         * Directory scanned for {@code *.jws}. A DIRECTORY, not a file: an installation holds a
         * SET of licenses and one path cannot express it.
         *
         * <p>Null means the default, {@code ${mh.home}/config/license/}, resolved lazily by
         * {@link ai.metaheuristic.ai.dispatcher.license.LicenseTokenSupplier} because it is
         * relative to {@code mh.home}, which is not known at property-binding time.
         */
        @Nullable
        public Path dir = null;

        /**
         * How long a verified aggregate is reused before re-reading and re-evaluating. This is
         * what bounds how long validity lags reality: a license expiring mid-run flips to EXPIRED
         * within this window plus the codec's 60s leeway.
         */
        @DurationUnit(ChronoUnit.SECONDS)
        public Duration cacheTtl = Duration.ofSeconds(60);
    }

    // plan 081: filled from Environment.getActiveProfiles() in setEnvironment(), which runs before postConstruct().
    // ${spring.profiles.active} doesn't show a profile added by Environment.addActiveProfile() (an EnvironmentPostProcessor)
    public String[] activeProfiles;

    public Set<String> activeProfilesSet;

    @Override
    public void setEnvironment(Environment environment) {
        this.activeProfiles = environment.getActiveProfiles();
        this.activeProfilesSet = Set.copyOf(Arrays.asList(this.activeProfiles));
    }

    /**
     * plan 079: the {@code local} 3A mechanism - HTTP Basic against MH's own accounts and the master admin. On by
     * default; the AWS assembly sets {@code mh.3a.local.enabled=false}, there is no password-based authentication there.
     */
    @Value("${mh.3a.local.enabled:true}")
    public boolean threeALocalEnabled = true;

    public final Dispatcher dispatcher = new Dispatcher();
    public final Processor processor = new Processor();
    public final Mhbp mhbp = new Mhbp();
    public final Standalone standalone = new Standalone();
    public final State state = new State();
    public final Function function = new Function();
    public final PublicKeyStore publicKeyStore = new PublicKeyStore();
    public final KeyStore keyStore = new KeyStore();
    public final Security security = new Security();
    public final License license = new License();

    @Nullable
    public String systemOwner = null;

    public String branding = METAHEURISTIC_PROJECT;

    @Nullable
    public List<String> corsAllowedOrigins = new ArrayList<>(List.of("*"));

    public boolean testing = false;
    public boolean eventEnabled = false;

    public Path home;

    public Path getHome() {
        if (home==null) {
            throw new IllegalArgumentException("property mh.home isn't specified");
        }
        return home;
    }

    // some fields, will be inited in postConstruct()
    public Path dispatcherTempPath;
    public Path dispatcherResourcesPath;
    public Path dispatcherPath;
    public Path dispatcherStoragePath;
    public Path dispatcherStorageVariablesPath;
    public Path dispatcherStorageGlobalVariablesPath;
    public Path dispatcherStorageFunctionsPath;
    public Path dispatcherStorageCacheVariablessPath;
    public Path processorPath;
    public Path processorResourcesPath;

    public EnumsApi.OS os = EnumsApi.OS.unknown;

    @SneakyThrows
    @PostConstruct
    public void postConstruct() {
        this.standalone.active = activeProfilesSet.contains(Consts.STANDALONE_PROFILE);
        dispatcherPath = getHome().resolve("dispatcher");
        Files.createDirectories(dispatcherPath);
        processorPath = getHome().resolve("processor");
        Files.createDirectories(processorPath);

        processOldParameters();

        if (dispatcher.enabled
            && (function.securityCheck==Enums.FunctionSecurityCheck.always || (function.securityCheck==Enums.FunctionSecurityCheck.skip_trusted && !function.trusted.dispatcher))
            && publicKeyStore.key.length==0) {
            throw new GlobalConfigurationException("mh.dispatcher.public-key wasn't configured for dispatcher (file application.properties) but mh.dispatcher.function-signature-required is true (default value)");
        }
        if (dispatcher.asset.mode== EnumsApi.DispatcherAssetMode.replicated && S.b(dispatcher.asset.sourceUrl)) {
            throw new GlobalConfigurationException("Wrong value of assertSourceUrl, must be not null when dispatcherAssetMode==EnumsApi.DispatcherAssetMode.replicate");
        }
        // plan 079: the master admin is an account of the local 3A mechanism only - with SSO / IAM there is no password
        if (dispatcher.enabled && threeALocalEnabled) {
            if (S.b(dispatcher.masterUsername) || S.b(dispatcher.masterPassword)) {
                throw new GlobalConfigurationException(
                        "if dispatcher.enabled, then mh.dispatcher.master-username, " +
                                "and mh.dispatcher.master-password have to be not null");
            }
        }

        if (!dispatcher.enabled) {
            log.warn("Dispatcher wasn't enabled, assetMode will be set to DispatcherAssetMode.local");
            dispatcher.asset.mode = EnumsApi.DispatcherAssetMode.local;
        }

        if (dispatcher.enabled) {
            checkLicenseDir();
        }

        if (processor.enabled) {
            processorResourcesPath = processorPath.resolve(Consts.RESOURCES_DIR);
            Files.createDirectories(processorResourcesPath);

            // TODO 2019.04.26 right now the change of ownership is disabled
            //  but maybe will be required in future
//            checkOwnership(processorEnvHotDeployDir);
        }

        if (dispatcher.enabled) {
            dispatcherTempPath = dispatcherPath.resolve("temp");
            Files.createDirectories(dispatcherTempPath);

            dispatcherResourcesPath = dispatcherPath.resolve(Consts.RESOURCES_DIR);
            Files.createDirectories(dispatcherResourcesPath);

            dispatcherStoragePath = dispatcherPath.resolve(Consts.STORAGE_DIR);
            Files.createDirectories(dispatcherStoragePath);

            dispatcherStorageVariablesPath = dispatcherStoragePath.resolve(Consts.VARIABLES_DIR);
            Files.createDirectories(dispatcherStorageVariablesPath);

            dispatcherStorageGlobalVariablesPath = dispatcherStoragePath.resolve(Consts.GLOBAL_VARIABLES_DIR);
            Files.createDirectories(dispatcherStorageGlobalVariablesPath);

            dispatcherStorageFunctionsPath = dispatcherStoragePath.resolve(Consts.FUNCTIONS_DIR);
            Files.createDirectories(dispatcherStorageFunctionsPath);

            dispatcherStorageCacheVariablessPath = dispatcherStoragePath.resolve(Consts.CACHE_VARIABLES_DIR);
            Files.createDirectories(dispatcherStorageCacheVariablessPath);
        }
        initOperationSystem();

        logGlobals();
        logSystemEnvs();
        logGarbageCollectors();
//        logDeprecated();

    }

    /**
     * Says out loud what an unusable license dir costs. The scanner is deliberately silent about
     * it - a dir that isn't there simply yields no token, which is right at read time and useless
     * at boot: an admin who mistyped mh.license.dir would otherwise see a normal startup and an
     * unlicensed dispatcher with nothing connecting the two.
     *
     * Never fatal, unlike its neighbours in postConstruct(). A dispatcher with no license MUST
     * still boot - that is the state in which the admin opens the UI and installs one - and the
     * directory is only one of the two places a license can live; the database is the other, and
     * this says nothing about it.
     *
     * The default is resolved here rather than bound as a property default because it is relative
     * to mh.home, which isn't known at property-binding time.
     */
    private void checkLicenseDir() {
        final boolean explicitlyConfigured = license.dir!=null;
        final Path dir = explicitlyConfigured ? license.dir : getHome().resolve("config").resolve("license");
        final String source = explicitlyConfigured ? "mh.license.dir" : "the default";
        if (!Files.exists(dir)) {
            log.warn("01.264.010 the license dir ({}) doesn't exist: {}. No license is read from disk; "
                    + "any license installed through the UI is stored in the database and still works.", source, dir);
            return;
        }
        if (!Files.isDirectory(dir)) {
            log.warn("01.264.020 the license dir ({}) isn't a directory: {}. No license is read from disk.", source, dir);
            return;
        }
        if (!Files.isReadable(dir)) {
            log.warn("01.264.030 the license dir ({}) isn't readable: {}. No license is read from disk.", source, dir);
        }
    }

    @Nullable
    public PublicKey getPublicKey(String code) {
        for (Key key : publicKeyStore.key) {
            if (code.equals(key.code)) {
                return key.getPublicKey();
            }
        }
        return null;
    }

    private void processOldParameters() {
        if (Boolean.TRUE.equals(dispatcher.functionSignatureRequired)) {
            function.securityCheck = Enums.FunctionSecurityCheck.always;
        }
        if (dispatcher.publicKey!=null) {
            if (publicKeyStore.key==null || publicKeyStore.key.length==0) {
                publicKeyStore.key = new Key[1];
                publicKeyStore.key[0] = new Key(Consts.DEFAULT_PUBLIC_KEY_CODE, dispatcher.publicKey);
            }
            else {
                List<Key> keys = new ArrayList<>(List.of(publicKeyStore.key));
                if (keys.stream().allMatch(o->o.code.equals(Consts.DEFAULT_PUBLIC_KEY_CODE))) {
                    throw new IllegalStateException("Default PublicKey can't be declared in dispatcher.publicKey and in publicKeyStore.key at the same time.");
                }
                keys.add(new Key(Consts.DEFAULT_PUBLIC_KEY_CODE, dispatcher.publicKey));
                publicKeyStore.key = keys.toArray(new Key[0]);
            }
        }
    }

    @PreDestroy
    public void onExit() {
        state.shutdownInProgress = true;
    }

    private void logUlimitSh() {
        if (os==EnumsApi.OS.linux) {
            SystemProcessLauncher.ExecResult result = SystemProcessLauncher.execCmd(List.of("ulimit", "-Sn"), 10L, processor.taskConsoleOutputMaxLines);
            if (!result.ok) {
                log.warn("Error of getting ulimit");
                log.warn("\tresult.ok: {}",  result.ok);
                log.warn("\tresult.error: {}",  result.error);
                log.warn("\tresult.functionDir: {}",  result.functionDir !=null ? result.functionDir : null);
                log.warn("\tresult.systemExecResult: {}",  result.systemExecResult);
                return;
            }

            // at this point result.systemExecResult must be not null, it can be null only if result.ok==false, but see above
            if (Objects.requireNonNull(result.systemExecResult).exitCode!=0) {
                log.info("ulimit wasn't found");
                return;
            }
            log.info("ulimit -Sn: " + result.systemExecResult.console.toLowerCase().strip());
        }
    }

    private static void logGarbageCollectors() {
        log.info("Garbage collectors:");
        List<GarbageCollectorMXBean> beans = ManagementFactory.getGarbageCollectorMXBeans();
        for (GarbageCollectorMXBean bean : beans) {
            log.info("'\t"+ bean.getName());
        }
    }

    public void setBranding(String branding) {
        this.branding = S.b(branding) ? METAHEURISTIC_PROJECT : branding;
    }

    public void setCorsAllowedOrigins(List<String> corsAllowedOrigins) {
        if (corsAllowedOrigins.isEmpty()) {
            return;
        }
        this.corsAllowedOrigins = corsAllowedOrigins;
    }

    @Nullable
    private static KbFile toFile(@Nullable String dirAsString) {
        if (S.b(dirAsString)) {
            return null;
        }

        // special case for ./some-dir
        if (dirAsString.charAt(0) == '.' && (dirAsString.charAt(1) == '\\' || dirAsString.charAt(1) == '/')) {
            return new KbFile(dirAsString.substring(2));
        }
        return new KbFile(dirAsString);
    }


    // TODO 2019-07-28 need to handle this case
    //  https://stackoverflow.com/questions/37436927/utf-8-encoding-of-application-properties-attributes-in-spring-boot

    private static final List<Pair<String,String>> checkEnvs = List.of(
            Pair.of("MH_CORS_ALLOWED_ORIGINS", "MH_CORSALLOWEDORIGINS"),
            Pair.of("MH_THREAD_NUMBER_SCHEDULER", "MH_THREADNUMBER_SCHEDULER"),
            Pair.of("MH_PUBLIC_KEY", "MH_DISPATCHER_PUBLICKEY"),
            Pair.of("MH_DISPATCHER_ISSSLREQUIRED", "MH_IS_SSL_REQUIRED"),
            Pair.of("MH_DEFAULT_RESULT_FILE_EXTENSION", "MH_DEFAULT_RESULTFILEEXTENSION"),
            Pair.of("MH_IS_EVENT_ENABLED", "MH_ISEVENTENABLED"),
            Pair.of("MH_CHUNK_SIZE", "MH_DISPATCHER_CHUNKSIZE"),
            Pair.of("MH_DISPATCHER_ASSET_SOURCE_URL", "MH_DISPATCHER_ASSET_SOURCEURL")
    );

    private void initOperationSystem() {
        if (SystemUtils.IS_OS_WINDOWS) {
            os = EnumsApi.OS.windows;
        }
        else if (SystemUtils.IS_OS_LINUX) {
            os = EnumsApi.OS.linux;
        }
        else if (SystemUtils.IS_OS_MAC_OSX) {
            os = EnumsApi.OS.macos;
        }
        else {
            os = EnumsApi.OS.unknown;
        }
    }

    private static void checkOwnership(Path path, @Nullable String systemOwner) {
        try {

            FileSystem fileSystem = path.getFileSystem();
            UserPrincipalLookupService service = fileSystem.getUserPrincipalLookupService();

            log.info("Check ownership of {}", path.toAbsolutePath());
            log.info("File: " + path);
            log.info("Exists: " + Files.exists(path));
            log.info("-- owner before --");
            UserPrincipal owner = Files.getOwner(path);
            log.info("Owner: " + owner);

            final String username = System.getProperty("user.name");
            log.info("current user name from env: " + username);
            log.info("current user name from lookup service: " + service.lookupPrincipalByName(username));
            if (systemOwner!=null) {
                UserPrincipal userPrincipal = service.lookupPrincipalByName(systemOwner);

                log.info("-- lookup '"+systemOwner+"' --");
                log.info("Found UserPrincipal: " + userPrincipal);

                //changing owner
                Files.setOwner(path, userPrincipal);

                log.info("-- owner after --");
                owner = Files.getOwner(path);
                log.info("Owner: " + owner.getName());
            }
            else {
                log.info("new system owner wasn't defined");
            }
        } catch (IOException e) {
            log.error("An error while checking ownership of path " + path.toAbsolutePath(), e);
        }
    }

    private static void logSystemEnvs() {
        log.info("Current system properties:");
        Properties properties = System.getProperties();
        LinkedHashMap<String, String> collect = properties.entrySet().stream()
            .collect(Collectors.toMap(k -> k.getKey()!=null ? k.getKey().toString() : "null", e -> e.getValue()!=null ? e.getValue().toString() : "null"))
            .entrySet().stream().sorted(Map.Entry.comparingByKey())
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                (oldValue, newValue) -> oldValue, LinkedHashMap::new));

        collect.forEach( (o, o2) -> {
            if (o instanceof String s && Strings.CS.equalsAny(s, "java.class.path", "java.library.path", "line.separator")) {
                return;
            }
            log.info("'\t{}: {}", o, o2);
        });

        log.info("Metaheuristic command-line params: ");
        log.info("\tapp_uuid: " + APP_UUID);
    }

    private void logGlobals() {
        final Runtime rt = Runtime.getRuntime();
        log.warn("Memory, free: {}, max: {}, total: {}", rt.freeMemory(), rt.maxMemory(), rt.totalMemory());
        log.info("Current globals:");
        log.info("'\tOS: {}", os);
        log.info("'\tmh.home: {}", getHome());
        log.info("'\tcorsAllowedOrigins: {}", corsAllowedOrigins);
        log.info("'\tbranding: {}", branding);
        log.info("'\ttesting: {}", testing);
        log.info("'\tsecurity.sslRequired: {}", security.sslRequired);
        log.info("'\tmh.3a.local.enabled: {}", threeALocalEnabled);
        log.info("'\tdispatcher.enabled: {}", dispatcher.enabled);
        log.info("'\tdispatcher.dir: {}", dispatcherPath.toAbsolutePath().normalize());
        log.info("'\tdispatcher.functionSignatureRequired: {}", dispatcher.functionSignatureRequired);
        log.info("'\tdispatcher.masterUsername: {}", dispatcher.masterUsername);
        log.info("'\tdispatcher.publicKey: {}", dispatcher.publicKey!=null ? "provided" : "wasn't provided");
        log.info("'\tdispatcher.chunkSize: {}", dispatcher.chunkSize);
        log.info("'\tdispatcher.keepEventsInDb: {}", dispatcher.keepEventsInDb);
        log.info("'\tdispatcher.maxTriesAfterError: {}", dispatcher.maxTriesAfterError);
        log.info("'\tdispatcher.vault.bootUnlock.kekEnv: {}", dispatcher.vault.bootUnlock.kekEnv);
        log.info("'\tdispatcher.vault.bootUnlock.encryptedPassphrase: {}", dispatcher.vault.bootUnlock.encryptedPassphrase!=null ? "provided" : "wasn't provided");

        log.info("'\tdispatcher.timeout.gc: {}", dispatcher.timeout.gc);
        log.info("'\tdispatcher.timeout.artifactCleaner: {}", dispatcher.timeout.artifactCleaner);
        log.info("'\tdispatcher.timeout.updateBatchStatuses: {}", dispatcher.timeout.updateBatchStatuses);

        log.info("'\tdispatcher.asset.mode: {}", dispatcher.asset.mode);
        log.info("'\tdispatcher.asset.username: {}", dispatcher.asset.username);
        log.info("'\tdispatcher.asset.sourceUrl: {}", dispatcher.asset.sourceUrl);
        log.info("'\tdispatcher.asset.syncTimeout: {}", dispatcher.asset.getSyncTimeout());

        log.info("'\tdispatcher.rowsLimit.globalVariableTable: {}", dispatcher.rowsLimit.globalVariableTable);
        log.info("'\tdispatcher.rowsLimit.experiment: {}", dispatcher.rowsLimit.experiment);
        log.info("'\tdispatcher.rowsLimit.sourceCode: {}", dispatcher.rowsLimit.sourceCode);
        log.info("'\tdispatcher.rowsLimit.execContext: {}", dispatcher.rowsLimit.execContext);
        log.info("'\tdispatcher.rowsLimit.processor: {}", dispatcher.rowsLimit.processor);
        log.info("'\tdispatcher.rowsLimit.account: {}", dispatcher.rowsLimit.account);
        log.info("'\tdispatcher.rowsLimit.processor: {}", dispatcher.rowsLimit.processor);

        log.info("'\tprocessor.enabled: {}", processor.enabled);
        log.info("'\tprocessor.dir: {}", processorPath.toAbsolutePath().normalize());
        log.info("'\tprocessor.taskConsoleOutputMaxLines: {}", processor.taskConsoleOutputMaxLines);
        log.info("'\tprocessor.timeout.artifactCleaner: {}", processor.timeout.artifactCleaner);
        log.info("'\tprocessor.timeout.downloadFunction: {}", processor.timeout.downloadFunction);
        log.info("'\tprocessor.timeout.downloadResource: {}", processor.timeout.downloadResource);
        log.info("'\tprocessor.timeout.prepareFunctionForDownloading: {}", processor.timeout.prepareFunctionForDownloading);
        log.info("'\tprocessor.timeout.requestDispatcher: {}", processor.timeout.requestDispatcher);
        log.info("'\tprocessor.timeout.taskAssigner: {}", processor.timeout.taskAssigner);
        log.info("'\tprocessor.timeout.taskProcessor: {}", processor.timeout.taskProcessor);
        log.info("'\tprocessor.timeout.dispatcherContextInfo: {}", processor.timeout.dispatcherContextInfo);
    }
}

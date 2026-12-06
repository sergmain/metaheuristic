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

package ai.metaheuristic.ai.yaml.processor_status;

import ai.metaheuristic.commons.utils.GtiUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.BaseParams;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 *
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString
public class ProcessorStatusYaml implements BaseParams {

    public final int version=3;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Log {
        public boolean logRequested;
        public long requestedOn;

        @Nullable
        public Long logReceivedOn;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    @EqualsAndHashCode( of={"code","path"})
    public static class DiskStorage {
        public String code;
        public String path;
    }

    // event though at processor side a quatas is placed in env.yaml above all processors level
    // here it'll be placed at concrete processor
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Quota {
        public String tag;
        public int amount;
        // processor can disable specific tag. i.e. on scheduler basis
        public boolean disabled;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Quotas {
        public List<Quota> values = new ArrayList<>();
        public int limit;
        public int defaultValue;
        public boolean disabled;
    }

    @Data
    @NoArgsConstructor
    public static class Env {
        public final Map<String, String> mirrors = new ConcurrentHashMap<>();
        public final Map<String, String> envs = new ConcurrentHashMap<>();
        public final List<DiskStorage> disk = new ArrayList<>();
        public final Quotas quotas = new Quotas();
    }

    @Nullable
    public Env env;
    public GtiUtils.GitStatusInfo gitStatusInfo;
    public String schedule;
    public String sessionId;

    // TODO 2019-05-28, a multi-time-zoned deployment isn't supported right now
    //  it'll work but in some cases behaviour can be different
    //  need to change to UTC, Coordinated Universal Time
    // TODO 2020-10-11 actually, it's working in prod with multi-time-zoned.
    //  So need to decide about implementing the support of UTC
    // TODO 2022-04-30 actually, it isn't working correctly in multi-timezone environment
    //  tasks have been loosing periodically
    public long sessionCreatedOn;
    public String ip;
    public String host;

    // contains text of error which can occur while preparing a processor status

    public @Nullable List<String> errors = null;
    public boolean logDownloadable;
    public int taskParamsVersion;
    public EnumsApi.@Nullable OS os;

    public String currDir;

    @Nullable
    public Log log;

    // Stage 4: Processor's RSA public key, transported on every keep-alive.
    // Both fields are @Nullable — old Processors / legacy YAML have neither.
    @Nullable
    public String publicKeySpki;     // Base64 of X.509 SPKI DER

    @Nullable
    public String keyFingerprint;    // SHA-256 hex of the SPKI bytes

    // Processor's ML-KEM-1024 public key for the hybrid SealedSecret v2. Null for a Processor that predates it.
    @Nullable
    public String kemPublicKeySpki;  // Base64 of X.509 SPKI DER

    @Deprecated(forRemoval = true)
    // key - code of function, value - stae of function
    private @Nullable Map<String, EnumsApi.FunctionState> functions = new HashMap<>();

    @Deprecated(forRemoval = true)
    public @Nullable Map<String, EnumsApi.FunctionState> getFunctions() {
        return functions;
    }

    @Deprecated(forRemoval = true)
    public void setFunctions(Map<String, EnumsApi.FunctionState> functions) {
        this.functions = functions;
    }

    public void addError(String error) {
        if (errors==null) {
            errors = new ArrayList<>();
        }
        errors.add(error);
    }
}

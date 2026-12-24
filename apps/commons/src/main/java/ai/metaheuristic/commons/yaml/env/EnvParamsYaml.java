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
package ai.metaheuristic.commons.yaml.env;

import ai.metaheuristic.api.data.BaseParams;
import ai.metaheuristic.commons.exceptions.CheckIntegrityFailedException;
import lombok.*;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <p>Error code prefix: {@code 01.135.} (unique to this class).
 */
@Data
@NoArgsConstructor
@ToString
public class EnvParamsYaml implements BaseParams {

    public final int version=5;

    public boolean checkIntegrity() {
        if (!quotas.disabled && (quotas.defaultValue==0)) {
            throw new CheckIntegrityFailedException("(!quotas.disabled && (quotas.defaultValue==0))");
        }
        // cores holds every core of cores and of coreGroups, so an overlap of any two definitions is a repeated code
        final List<String> duplicates = EnvCoreCodeUtils.duplicateCodes(cores.stream().map(o->o.code).toList());
        if (!duplicates.isEmpty()) {
            throw new CheckIntegrityFailedException(
                "01.135.010 definitions of cores overlap - code of core is defined more than once in cores and coreGroups: " + String.join(", ", duplicates));
        }
        return true;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    @EqualsAndHashCode( of={"code","path"})
    public static class DiskStorage {
        public String code;
        public String path;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    @EqualsAndHashCode( of={"code"})
    public static class Core {
        public String code;
        @Nullable
        public String tags;
    }

    // a group of cores - code carries a range expression, e.g. proc-{1..10} or proc-{11}, see EnvCoreCodeUtils
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    @EqualsAndHashCode( of={"code"})
    public static class CoreGroup {
        public String code;
        @Nullable
        public String tags;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Quota {
        public String tag;
        public int amount;
        // string representation of ai.metaheuristic.ai.commons.dispatcher_schedule.DispatcherSchedule
        @Nullable
        public String processingTime;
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
    @AllArgsConstructor
    @NoArgsConstructor
    public static class VerifyEnv {
        public boolean run = false;
        @Nullable
        public String params;
        @Nullable
        public String responsePattern;
        @Nullable
        public String expectedResponse;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Env {
        public String code;
        public String exec;
        @Nullable
        public VerifyEnv verify;
    }

    public final Map<String, String> mirrors = new ConcurrentHashMap<>();
    public final List<Env> envs = new ArrayList<>();
    public final List<DiskStorage> disk = new ArrayList<>();
    public final List<Core> cores = new ArrayList<>();
    // stays empty in memory: while env.yaml is upgraded, every group is replaced with the cores it stands for and
    // they are added to cores (see EnvParamsYamlUtilsV5). Kept empty, a dumped env.yaml doesn't expand the same
    // groups a second time when it is read back. The list exists for the same set of fields as EnvParamsYamlV5
    public final List<CoreGroup> coreGroups = new ArrayList<>();
    public final Quotas quotas = new Quotas();

}

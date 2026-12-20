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

package ai.metaheuristic.api.data.exec_context;

import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.BaseParams;
import ai.metaheuristic.api.data.function.SimpleFunctionDefinition;
import ai.metaheuristic.api.sourcing.DiskInfo;
import ai.metaheuristic.api.sourcing.GitInfo;
import lombok.*;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V2 of {@link ExecContextParams} (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 3, DSL v3): V1 plus
 * {@link ProcessV2#anchor}, the anchor a process declares ({@code anchor ID}); V1's pre/post Functions are gone - they
 * are not supported anymore and V1's upgrade already dropped them.
 */
@Data
public class ExecContextParamsV2 implements BaseParams {

    public final int version = 2;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VariableDeclarationV2 {
        public List<String> globals;
        public final List<VariableV2> inputs = new ArrayList<>();
        public final List<VariableV2> outputs = new ArrayList<>();
        public final Map<String, Map<String, String>> inline = new HashMap<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VariableV2 {
        public String name;
        public EnumsApi.VariableContext context;
        public EnumsApi.@Nullable DataSourcing sourcing = EnumsApi.DataSourcing.dispatcher;
        @Nullable
        public GitParamsV2 git;
        @Nullable
        public DiskParamsV2 disk;
        @Nullable
        public Boolean parentContext;
        @Nullable
        public String type;
        @Nullable
        private Boolean nullable;

        // This field is used as an extension for creating a download link
        @Nullable
        public String ext;

        public void setSourcing(EnumsApi.DataSourcing sourcing) {
            this.sourcing = sourcing;
        }
        public EnumsApi.DataSourcing getSourcing() {
            return sourcing==null ? EnumsApi.DataSourcing.dispatcher : sourcing;
        }

        @SuppressWarnings("SimplifiableConditionalExpression")
        public Boolean getNullable() {
            return nullable==null ? false : nullable;
        }

        public void setNullable(Boolean nullable) {
            this.nullable = nullable;
        }

        public VariableV2(String name) {
            this.name = name;
        }

        public VariableV2(EnumsApi.DataSourcing sourcing, String name) {
            this.sourcing = sourcing;
            this.name = name;
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FunctionDefinitionV2 implements SimpleFunctionDefinition {
        public String code;
        @Nullable
        public String params;
        public EnumsApi.FunctionExecContext context = EnumsApi.FunctionExecContext.external;
        public EnumsApi.FunctionRefType refType = EnumsApi.FunctionRefType.code;

        public FunctionDefinitionV2(String code) {
            this.code = code;
        }

        public FunctionDefinitionV2(String code, EnumsApi.FunctionExecContext context) {
            this.code = code;
            this.context = context;
        }
    }

    @Data
    @ToString
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CacheV2 {
        public boolean enabled;
        public boolean omitInline;
        public boolean cacheMeta;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExecContextGraphV2 {
        public Long rootExecContextId;
        public Long parentExecContextId;
        public String graph = ConstsApi.EMPTY_GRAPH;
    }

    /**
     * !!!!!!!
     * after adding new field,
     * add new mapping in
     * ai.metaheuristic.ai.dispatcher.source_code.graph.SourceCodeGraphLanguageYaml#toProcessForExecCode
     *
     */
    @Data
    @EqualsAndHashCode(of = {"processCode"})
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProcessV2 {

        public String processName;
        public String processCode;

        public String internalContextId;

        public FunctionDefinitionV2 function;

        public EnumsApi.@Nullable SourceCodeSubProcessLogic logic;

        /**
         * Timeout before terminating a process with function
         * value in seconds
         * null or 0 mean the infinite execution
         */
        @Nullable
        public Long timeoutBeforeTerminate;
        public final List<VariableV2> inputs = new ArrayList<>();
        public final List<VariableV2> outputs = new ArrayList<>();
        public List<Map<String, String>> metas = new ArrayList<>();

        @Nullable
        public CacheV2 cache;
        @Nullable
        public String tag;
        public int priority;
        @Nullable
        public String condition;

        @Nullable
        public Integer triesAfterError;

        @Nullable
        public GraftV2 graft;

        /** DSL v3 (072): the anchor this process declares, null when none. */
        @Nullable
        public String anchor;

        public ProcessV2(String processName, String processCode, String internalContextId, FunctionDefinitionV2 function) {
            this.processName = processName;
            this.processCode = processCode;
            this.internalContextId = internalContextId;
            this.function = function;
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GroupV2 {
        public String name;
        public final List<ProcessV2> body = new ArrayList<>();
        public final List<VariableV2> inputs = new ArrayList<>();
        public final List<VariableV2> outputs = new ArrayList<>();
        @Nullable
        public String internalContextId;
        @Nullable
        public String resetPointProcessCode;

        public GroupV2(String name) {
            this.name = name;
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GraftV2 {
        public String groupName;
        public final List<String> inputBindings = new ArrayList<>();
        public final List<String> outputBindings = new ArrayList<>();
        @Nullable
        public String driver;
        @Nullable
        public String at;
        // DSL v4 (078): optional, absent from records written before it - no new version is needed
        @Nullable
        public String repeatUntil;
        @Nullable
        public Integer repeatMax;
        public final List<CarryV2> repeatCarry = new ArrayList<>();

        public GraftV2(String groupName) {
            this.groupName = groupName;
        }
    }

    // DSL v4 (078): optional, absent from records written before it - no new version is needed
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CarryV2 {
        public String output;
        public String input;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GitParamsV2 {
        public String repo;
        // right now it'll be always as origin
//        public String remote;
        public String branch;
        public String commit;
        public String path;

        @Nullable
        public static GitParamsV2 from(@Nullable GitInfo git) {
            return git==null ? null : new GitParamsV2(git.repo, git.branch, git.commit, git.path);
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DiskParamsV2 {
        public String mask;
        public String code;
        public String path;

        @Nullable
        public static DiskParamsV2 from(@Nullable DiskInfo disk) {
            return disk==null ? null : new DiskParamsV2(disk.mask, disk.code, disk.path);
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GitSourceInfoV2 {
        public String functionCode;
        public GitParamsV2 git;
    }

    @Data
    @NoArgsConstructor
    public static class GitSourcesV2 {
        public final List<GitSourceInfoV2> gitSourceInfos = new ArrayList<>();
    }

    public boolean clean;
    public String sourceCodeUid;

    @Nullable
    public String desc;

    public final List<ProcessV2> processes = new ArrayList<>();
    public final List<GroupV2> groups = new ArrayList<>();
    public final VariableDeclarationV2 variables = new VariableDeclarationV2();

    // this graph is for creating tasks dynamically
    public String processesGraph = ConstsApi.EMPTY_GRAPH;

    // Option 5d: dynamic column names for UI state table
    // key = column index, value = display name (function/process name)
    // When populated, this map defines columns instead of processCodes from topology
    public final Map<Integer, String> columnNames = new LinkedHashMap<>();

    @Nullable
    public ExecContextGraphV2 execContextGraph;

    // git revisions this ExecContext is pinned to; null when no git-sourced Function is in the DAG
    @Nullable
    public GitSourcesV2 gitSources;
}

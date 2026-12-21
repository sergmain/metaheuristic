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

package ai.metaheuristic.ai.dispatcher.data;

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.BaseDataClass;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.exec_context.ExecContextsListItem;
import ai.metaheuristic.api.dispatcher.SourceCode;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static ai.metaheuristic.api.EnumsApi.OperationStatus.OK;

/**
 * @author Serge
 * Date: 1/18/2020
 * Time: 4:41 PM
 */
@SuppressWarnings("unused")
public class SourceCodeData {

    public record OperationStatusWithSourceCodeId(OperationStatusRest status, @Nullable Long sourceCodeId) {
        public OperationStatusWithSourceCodeId(OperationStatusRest status, @Nullable Long sourceCodeId) {
            if (status.status==OK && sourceCodeId==null) {
                throw new IllegalStateException("(status.status==OK && sourceCodeId==null)");
            }
            this.status = status;
            this.sourceCodeId = null;
        }
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SourceCodeUid {
        public Long id;
        public String uid;
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SimpleSourceCodeUid extends BaseDataClass {
        public SourceCodeUid simpleSourceCode;

        @JsonCreator
        public SimpleSourceCodeUid(
            @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
            @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public SimpleSourceCodeUid(List<String> errorMessage) {
            this.errorMessages = errorMessage;
        }

        public SimpleSourceCodeUid(String errorMessage) {
            this.errorMessages = Collections.singletonList(errorMessage);
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SourceCodeUidsForCompany extends BaseDataClass {
        public List<SourceCodeUid> items;

        @JsonCreator
        public SourceCodeUidsForCompany(
            @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
            @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SourceCodesForCompany extends BaseDataClass {
        public List<SourceCode> items;

        @JsonCreator
        public SourceCodesForCompany(
            @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
            @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }
    }

    public record SourceCodeListItem(Long id, String uid, @Nullable Long companyId, @Nullable String latch, boolean valid) {}

    /**
     * One SourceCode of the 'Started ECs' page together with its ExecContexts which are in the requested state(s)
     */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SourceCodeWithExecContexts {
        public SourceCode sourceCode;
        public List<ExecContextsListItem> execContexts = new ArrayList<>();
    }

    /**
     * The parent of an ExecContext of the 'Started ECs' page which has one - the ExecContext which created it, e.g. by
     * mh.exec-source-code or by NRVV's capability step.
     *
     * @param rootId the root of the tree, the same as id for a child of a root
     * @param state EnumsApi.ExecContextState code, UNKNOWN when the parent doesn't exist anymore
     * @param execState the name of state
     * @param sourceCodeId null when the parent or its SourceCode doesn't exist anymore
     * @param sourceCodeUid null when the parent or its SourceCode doesn't exist anymore
     */
    public record ParentExecContext(Long id, Long rootId, int state, String execState, @Nullable Long sourceCodeId, @Nullable String sourceCodeUid) {}

    /**
     * The 'Started ECs' page - not paged, a SourceCode without an ExecContext in the requested state(s) isn't listed at all
     */
    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class SourceCodesWithExecContextsResult extends BaseDataClass {
        public List<SourceCodeWithExecContexts> items = new ArrayList<>();
        // keyed by the id of a listed ExecContext which has a parent; a root isn't a key
        public Map<Long, ParentExecContext> parents = new LinkedHashMap<>();
        public EnumsApi.DispatcherAssetMode assetMode;
        public List<String> experiments = new ArrayList<>();
        public List<String> batches = new ArrayList<>();

        @JsonCreator
        public SourceCodesWithExecContextsResult(
            @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
            @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }
    }

}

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

package ai.metaheuristic.ai.dispatcher.source_code;

import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextsListItem;
import ai.metaheuristic.api.dispatcher.ExecContext;
import ai.metaheuristic.api.dispatcher.SourceCode;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
public class SourceCodeUtils {

    private static final Pattern VARIABLE_NAME_CHARS_PATTERN = Pattern.compile("^[A-Za-z0-9_-][A-Za-z0-9._-]*$");
    // source "mh-factorial-recursion-1.17" (strict) {
    private static final Pattern MHSC_PATTERN = Pattern.compile("^\\s*source\\s+\"[a-zA-Z][a-zA-Z0-9\\-\\.]*\"\\s+(\\(.*\\)\\s+)?\\{");

    public static EnumsApi.SourceCodeValidateStatus isVariableNameOk(String name) {
        Matcher m = VARIABLE_NAME_CHARS_PATTERN.matcher(name);
        return m.matches() ? EnumsApi.SourceCodeValidateStatus.OK : EnumsApi.SourceCodeValidateStatus.WRONG_FORMAT_OF_VARIABLE_NAME_ERROR;
    }


    /**
     * Parse latch string into a map of code -> count.
     */
    public static Map<String, Integer> parseLatch(@Nullable String latch) {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (latch == null || latch.isBlank()) {
            return result;
        }
        String[] pairs = latch.split(";");
        for (String pair : pairs) {
            String trimmed = pair.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int colonIdx = trimmed.indexOf(':');
            if (colonIdx <= 0 || colonIdx == trimmed.length() - 1) {
                log.warn("568.040 Invalid latch pair format: '{}'", trimmed);
                continue;
            }
            String code = trimmed.substring(0, colonIdx);
            try {
                int count = Integer.parseInt(trimmed.substring(colonIdx + 1));
                result.put(code, count);
            } catch (NumberFormatException e) {
                log.warn("568.080 Invalid latch count in pair: '{}'", trimmed);
            }
        }
        return result;
    }

    /**
     * Check if all latch counts are zero (or latch is empty).
     * Returns true if deletion is allowed.
     */
    public static boolean isDeleteAllowed(@Nullable String latch) {
        if (latch == null || latch.isBlank()) {
            return true;
        }
        Map<String, Integer> map = parseLatch(latch);
        return map.values().stream().allMatch(count -> count <= 0);
    }

    /**
     * Serialize latch map back to string. Removes entries with count <= 0.
     */
    public static String serializeLatch(Map<String, Integer> latchMap) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> entry : latchMap.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(';');
            }
            sb.append(entry.getKey()).append(':').append(entry.getValue());
        }
        return sb.toString();
    }

    /**
     * Check if a specific latch code is present (count > 0) in the latch string.
     */
    public static boolean present(String code, @Nullable String latch) {
        if (latch == null || latch.isBlank()) {
            return false;
        }
        Map<String, Integer> map = parseLatch(latch);
        Integer count = map.get(code);
        return count != null && count > 0;
    }

    /**
     * Parse a list of ExecContext state names, as they arrive from UI, into a list of EnumsApi.ExecContextState.
     * Blank and unknown names are silently skipped, so a malformed filter degrades to 'no filter' instead of an error.
     */
    public static List<EnumsApi.ExecContextState> parseExecContextStates(@Nullable Collection<String> states) {
        if (states==null || states.isEmpty()) {
            return List.of();
        }
        return states.stream()
                .filter(o -> o!=null && !o.isBlank())
                .map(o -> EnumsApi.ExecContextState.from(o.strip().toUpperCase()))
                .filter(o -> o!=EnumsApi.ExecContextState.UNKNOWN)
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * States of ExecContexts which the 'Started ECs' page lists: STARTED always, STOPPED as well with its 'include stopped' toggler on
     */
    public static List<EnumsApi.ExecContextState> startedExecContextsPageStates(boolean includeStopped) {
        return includeStopped
                ? List.of(EnumsApi.ExecContextState.STARTED, EnumsApi.ExecContextState.STOPPED)
                : List.of(EnumsApi.ExecContextState.STARTED);
    }

    /**
     * Group the rows of ExecContextRepository.findAllListItemsWithSourceCodeIdByExecStates() by SourceCode.
     * A row is {sourceCodeId, id, createdOn, valid, completedOn, state, rootExecContextId}; rootExecContextId isn't part
     * of an ExecContextsListItem, see rootIdsOf(). The order of the rows is kept inside each group, a row without
     * sourceCodeId is skipped.
     */
    public static Map<Long, List<ExecContextsListItem>> groupListItemsBySourceCodeId(List<Object[]> rows) {
        return rows.stream()
                .filter(row -> row[0]!=null)
                .collect(Collectors.groupingBy(
                        row -> ((Number) row[0]).longValue(),
                        LinkedHashMap::new,
                        Collectors.mapping(SourceCodeUtils::toExecContextsListItem, Collectors.toList())));
    }

    private static ExecContextsListItem toExecContextsListItem(Object[] row) {
        return new ExecContextsListItem(
                ((Number) row[1]).longValue(),
                ((Number) row[2]).longValue(),
                Boolean.TRUE.equals(row[3]),
                row[4]==null ? null : ((Number) row[4]).longValue(),
                ((Number) row[5]).intValue());
    }

    /**
     * Pair the SourceCodes with their ExecContexts.
     *
     * @param sourceCodeIds SourceCodes of a company, in the order in which they are listed
     * @param execContextsBySourceCodeId ExecContexts grouped by sourceCodeId, as groupListItemsBySourceCodeId() returns them
     * @param sourceCodeFinder a SourceCode by its id, null when it doesn't exist anymore
     * @param isListed false for a SourceCode which must not be listed, i.e. an archived one
     * @return only SourceCodes which have at least one ExecContext, in the order of sourceCodeIds
     */
    public static <T extends SourceCode> List<SourceCodeData.SourceCodeWithExecContexts> pairSourceCodesWithExecContexts(
            List<Long> sourceCodeIds, Map<Long, List<ExecContextsListItem>> execContextsBySourceCodeId,
            Function<Long, @Nullable T> sourceCodeFinder, Predicate<T> isListed) {
        return sourceCodeIds.stream()
                .filter(id -> !execContextsBySourceCodeId.getOrDefault(id, List.of()).isEmpty())
                .map(id -> {
                    T sc = sourceCodeFinder.apply(id);
                    return sc==null || !isListed.test(sc) ? null : new SourceCodeData.SourceCodeWithExecContexts(sc, execContextsBySourceCodeId.get(id));
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    /**
     * rootExecContextId of each listed ExecContext which has one, keyed by its id, in the order of rows.
     *
     * @param rows rows of ExecContextRepository.findAllListItemsWithSourceCodeIdByExecStates() - the 7th column is
     *             rootExecContextId, null for a root; a row without it counts as a root's
     * @param listed what the page lists, as pairSourceCodesWithExecContexts() returns it - a row of an ExecContext which
     *               isn't listed (another company's, an archived SourceCode's) is skipped
     */
    public static Map<Long, Long> rootIdsOf(List<Object[]> rows, List<SourceCodeData.SourceCodeWithExecContexts> listed) {
        final Set<Long> listedIds = listed.stream().flatMap(o -> o.execContexts.stream()).map(o -> o.id).collect(Collectors.toSet());
        return rows.stream()
                .filter(row -> row.length > 6 && row[6]!=null)
                .filter(row -> listedIds.contains(((Number) row[1]).longValue()))
                .collect(Collectors.toMap(
                        row -> ((Number) row[1]).longValue(),
                        row -> ((Number) row[6]).longValue(),
                        (first, second) -> first,
                        LinkedHashMap::new));
    }

    /**
     * The parents of the listed ExecContexts which have one, keyed by the listed ExecContext's id; a root isn't a key.
     *
     * @param rootIds rootExecContextId of each listed ExecContext which has one, keyed by its id - see rootIdsOf()
     * @param graphParentOf the parent which an ExecContext's params name (execContextGraph.parentExecContextId), null
     *                      when they name none - the root is the parent then
     * @param execContextFinder an ExecContext by its id, null when it doesn't exist anymore
     * @param sourceCodeFinder a SourceCode by its id, null when it doesn't exist anymore
     */
    public static <E extends ExecContext, T extends SourceCode> Map<Long, SourceCodeData.ParentExecContext> parentsOf(
            Map<Long, Long> rootIds, Function<Long, @Nullable Long> graphParentOf,
            Function<Long, @Nullable E> execContextFinder, Function<Long, @Nullable T> sourceCodeFinder) {
        // children of one parent share it - each parent is looked up once
        final Map<Long, SourceCodeData.ParentExecContext> byParentId = new HashMap<>();
        final Map<Long, SourceCodeData.ParentExecContext> parents = new LinkedHashMap<>();
        rootIds.forEach((id, rootId) -> {
            final Long parentId = Objects.requireNonNullElse(graphParentOf.apply(id), rootId);
            parents.put(id, byParentId.computeIfAbsent(parentId, o -> parentOf(o, rootId, execContextFinder, sourceCodeFinder)));
        });
        return parents;
    }

    private static <E extends ExecContext, T extends SourceCode> SourceCodeData.ParentExecContext parentOf(
            Long parentId, Long rootId, Function<Long, @Nullable E> execContextFinder, Function<Long, @Nullable T> sourceCodeFinder) {
        final E parent = execContextFinder.apply(parentId);
        if (parent==null) {
            return new SourceCodeData.ParentExecContext(parentId, rootId,
                    EnumsApi.ExecContextState.UNKNOWN.code, EnumsApi.ExecContextState.UNKNOWN.toString(), null, null);
        }
        final T sourceCode = parent.getSourceCodeId()==null ? null : sourceCodeFinder.apply(parent.getSourceCodeId());
        return new SourceCodeData.ParentExecContext(parentId, rootId, parent.getState(), EnumsApi.ExecContextState.from(parent.getState()),
                sourceCode==null ? null : sourceCode.getId(), sourceCode==null ? null : sourceCode.getUid());
    }

    public static EnumsApi.SourceCodeLang determineLang(String sourceCodeAsStr) {
        boolean mhsc = MHSC_PATTERN.matcher(sourceCodeAsStr).find();
        return mhsc ?  EnumsApi.SourceCodeLang.mhsc : EnumsApi.SourceCodeLang.yaml;
    }
}

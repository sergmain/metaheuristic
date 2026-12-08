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

package ai.metaheuristic.ai.dispatcher.variable;

import ai.metaheuristic.ai.dispatcher.beans.Variable;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Read-only lookups of a Variable which return a detached Variable object.
 *
 * <p>A separate bean, not a method of {@link VariableTxService}: the lookup runs in its own transaction, which a call
 * from inside VariableTxService would not get (a self-call bypasses the transactional proxy).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class VariableReadOnlyTxService {

    private final VariableTxService variableTxService;

    /**
     * The Variable named {@code variable} visible from {@code taskContextId} - the nearest one up the context ancestry
     * ({@link VariableTxService#findVariableInAllInternalContextsAsVariableSearch}).
     *
     * <p>The read runs in a NEW read-only transaction which always ends in rollback, so a caller's transaction is
     * suspended and never marked. The returned Variable is detached. Being a new transaction, it sees only committed
     * rows: a Variable created in the caller's still-open transaction is not found - such a caller uses
     * {@code VariableTxService.findVariableInAllInternalContextsAsVariableSearch} instead.
     */
    @Nullable
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Variable findVariableInAllInternalContexts(String variable, String taskContextId, Long execContextId) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return variableTxService.findVariableInAllInternalContextsAsVariableSearch(variable, taskContextId, execContextId).variable();
    }
}

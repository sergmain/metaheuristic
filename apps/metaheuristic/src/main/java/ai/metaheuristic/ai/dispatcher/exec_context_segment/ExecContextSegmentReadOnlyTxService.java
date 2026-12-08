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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * {@code ExecContextSegmentTxService#ctxOf} in its own bean: {@code @Transactional} works only through the Spring proxy,
 * which a call from inside ExecContextSegmentTxService bypasses.
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextSegmentReadOnlyTxService {

    private final TaskTxService taskTxService;

    /**
     * The taskContextId of Task {@code taskId}, read in a new transaction which always ends in rollback. The transaction
     * marks itself rollback-only first: {@link TaskTxService#findByIdReadOnly} joins it and marks it rollback-only too,
     * which without this would make its commit throw {@code UnexpectedRollbackException}.
     */
    @Transactional(readOnly=true, propagation = Propagation.REQUIRES_NEW)
    public String ctxOf(Long taskId) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        final TaskImpl t = taskTxService.findByIdReadOnly(taskId);
        if (t == null) {
            throw new IllegalStateException("01.913.090 Task #" + taskId + " not found");
        }
        return t.getTaskParamsYaml().task.taskContextId;
    }
}

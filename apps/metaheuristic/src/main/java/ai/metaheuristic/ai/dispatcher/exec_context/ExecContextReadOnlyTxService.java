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

package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * The read-only lookup of an ExecContext behind {@link ExecContextCache#findById(Long, boolean)} with {@code detached=true}.
 *
 * <p>A separate bean, not a method of {@link ExecContextTxService}: ExecContextTxService depends on ExecContextCache, so
 * ExecContextCache depending on ExecContextTxService would be a circular dependency.
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextReadOnlyTxService {

    private final ExecContextRepository execContextRepository;

    /**
     * An ExecContext for code which runs without a transaction (the caller asserts it with
     * {@code TxUtils.checkTxNotExists()}, or it is an entry point with no transaction: a REST or MCP handler, a scheduler,
     * a queue thread). The read runs in its own read-only transaction which always ends in rollback. {@code findById} goes
     * through {@code EntityManager.find}, so the ExecContextImpl second-level cache region is used - the JPQL
     * {@link ExecContextRepository#findByIdNullable} runs its SQL every time. The returned ExecContext is detached.
     *
     * <p>Inside a caller's transaction use {@link ExecContextCache#findById(Long)}: joined to the caller's transaction, this
     * method would mark it rollback-only - the caller's writes are rolled back and its commit throws
     * {@code UnexpectedRollbackException}. The one exception is a {@code @Transactional(readOnly = true)} caller which
     * marks its own transaction rollback-only as its first statement: its commit sees the caller's own rollback-only
     * flag first and ends in a plain rollback, without the exception.
     */
    @Nullable
    @Transactional(readOnly = true)
    public ExecContextImpl findByIdReadOnly(Long execContextId) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return execContextRepository.findById(execContextId).orElse(null);
    }
}

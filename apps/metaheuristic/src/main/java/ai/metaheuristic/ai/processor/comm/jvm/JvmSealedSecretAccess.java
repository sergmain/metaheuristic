/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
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

package ai.metaheuristic.ai.processor.comm.jvm;

import ai.metaheuristic.ai.dispatcher.secret.SealedSecretService;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.SealedSecret;
import ai.metaheuristic.commons.comm.SealedSecretAccess;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * plan 081: comm-jvm - the sealed secret straight from SealedSecretService, its Outcome mapped as
 * SealedSecretRestController.fetch maps it to an HTTP status.
 */
@Service
@Slf4j
@Profile("processor & dispatcher & comm-jvm")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class JvmSealedSecretAccess implements SealedSecretAccess {

    private final SealedSecretService sealedSecretService;

    @Override
    public CommResult<SealedSecret> sealedSecret(String dispatcherUrl, long processorId, long companyId, String keyCode) {
        if (keyCode.isBlank()) {
            return CommResult.other(400);
        }
        final SealedSecretService.Outcome outcome = sealedSecretService.sealFor(processorId, companyId, keyCode);
        return switch (outcome.reason()) {
            case OK -> {
                final SealedSecretService.SealedPayload p = outcome.payload();
                yield p==null
                    ? CommResult.of(CommStatus.SERVER_ERROR)
                    : CommResult.ok(new SealedSecret(p.sealed(), p.fingerprint(), p.issuedOn(), p.notAfter()));
            }
            case PROCESSOR_NOT_ENROLLED -> CommResult.of(CommStatus.NOT_FOUND);
            case VAULT_LOCKED -> CommResult.of(CommStatus.LOCKED);
            case VAULT_ENTRY_MISSING -> CommResult.of(CommStatus.GONE);
            case INTERNAL_ERROR -> CommResult.of(CommStatus.SERVER_ERROR);
        };
    }
}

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

package ai.metaheuristic.threea.sso;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * plan 079, item 15: a person in several mapped groups picks one. The UI posts the selection token it got in the
 * fragment and the chosen mapping; the answer is a session token, or the reason of a refusal.
 *
 * <p>Anonymous - the selection token is the credential - so it is under {@code /rest/v1/dispatcher/anon/}, which the
 * security chain lets through; the plan's {@code /rest/v1/sso/select} would fall under {@code /rest/**}, which needs an
 * authentication the person doesn't have yet.
 */
@RestController
@RequestMapping("/rest/v1/dispatcher/anon/sso")
public class SsoSelectionController {

    public record SelectRequest(@Nullable String token, long mappingId) {}

    public record SelectResponse(@Nullable String token, @Nullable String error) {}

    private final SsoSessions sessions;

    public SsoSelectionController(SsoSessions sessions) {
        this.sessions = sessions;
    }

    @PostMapping("/select")
    public ResponseEntity<SelectResponse> select(@RequestBody SelectRequest request) {
        return switch (sessions.select(request.token(), request.mappingId())) {
            case SsoSessions.Token t -> ResponseEntity.ok(new SelectResponse(t.token(), null));
            case SsoSessions.Refused r -> ResponseEntity
                    .status(SsoSessions.INVALID_SELECTION_TOKEN.equals(r.reason()) ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN)
                    .body(new SelectResponse(null, r.reason()));
            case SsoSessions.Choose c -> throw new IllegalStateException("a selection yields a session token or a refusal, never a new choice");
        };
    }
}

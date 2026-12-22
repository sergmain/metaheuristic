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

package ai.metaheuristic.commons.comm;

import org.jspecify.annotations.Nullable;

/**
 * @param status the outcome
 * @param value the payload, present when the call returned one
 * @param detail the HTTP code for {@link CommStatus#OTHER}, the exception's class name for
 *               {@link CommStatus#UNREACHABLE}, else null
 */
public record CommResult<T>(CommStatus status, @Nullable T value, @Nullable String detail) {

    public static <T> CommResult<T> of(CommStatus status) {
        return new CommResult<>(status, null, null);
    }

    public static <T> CommResult<T> ok(@Nullable T value) {
        return new CommResult<>(CommStatus.OK, value, null);
    }

    public static <T> CommResult<T> unreachable(Throwable th) {
        return new CommResult<>(CommStatus.UNREACHABLE, null, th.getClass().getName());
    }

    public static <T> CommResult<T> other(int httpCode) {
        return new CommResult<>(CommStatus.OTHER, null, Integer.toString(httpCode));
    }
}

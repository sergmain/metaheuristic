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

package ai.metaheuristic.ai.spi;

/**
 * 076 (decisions 2.1.14, 2.3.12): the entry point through which a plugin writes into an existing ExecContext - it names
 * Tasks and parts, MH resolves the part records, owns the lock order and the retry.
 *
 * <p>Phase 7 brings only {@link Part}, which MH's own code uses as well ({@code SegmentLocks}); the entry point comes in
 * Phase 8.
 */
public class ExecContextSegmentSpi {

    /** The parts of a segment, each a record with a lock of its own - in the order their locks are taken (2.1.10). */
    public enum Part { GRAPH, TASK_STATE, VARIABLE_STATE }
}

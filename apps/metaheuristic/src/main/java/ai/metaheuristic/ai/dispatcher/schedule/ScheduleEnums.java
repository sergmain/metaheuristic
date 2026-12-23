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

package ai.metaheuristic.ai.dispatcher.schedule;

/**
 * Date: 12/22/2026
 */
public final class ScheduleEnums {

    /** COMPLETED - no occurrence is left: a ONCE has fired, or the end date has been reached. */
    public enum State { ENABLED, DISABLED, COMPLETED }

    /** TIMER - the clock made the run, MANUAL - a person or an agent did ("run now"). */
    public enum RunKind { TIMER, MANUAL }

    /**
     * CLAIMED and LAUNCHED are the open states: the run is still going. A CLAIMED run has no ExecContext - it becomes
     * LAUNCHED in the transaction which creates the ExecContext.
     */
    public enum RunState {
        CLAIMED, LAUNCHED, FINISHED, FINISHED_WITH_ERRORS, EXEC_CONTEXT_DELETED, LAUNCH_FAILED, CANCELLED, SKIPPED, MISSED;

        public boolean isOpen() {
            return this == CLAIMED || this == LAUNCHED;
        }
    }

    /** AFTER_END - the period is counted from the end of the previous run; ONCE - one date and time, one run. */
    public enum CadenceKind { CRON, INTERVAL, AFTER_END, ONCE }

    /** What becomes of occurrences nobody launched in time: one late run for all of them, or none. */
    public enum Missed { FIRE_ONCE, DROP }

    /** PREFIX - the one SourceCode, neither archived nor invalid, whose uid starts with the given one. */
    public enum UidMatch { EXACT, PREFIX }

    /** A value of an input Variable which is known only when a run is launched. */
    public enum FireValue { SCHEDULED_ON, FIRED_ON, RUN_ID }

    private ScheduleEnums() {}
}

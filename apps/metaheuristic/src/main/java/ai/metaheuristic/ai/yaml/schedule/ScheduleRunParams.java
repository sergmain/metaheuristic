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

package ai.metaheuristic.ai.yaml.schedule;

import ai.metaheuristic.api.data.BaseParams;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Data;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 *
 * <p>The detail of one run of a schedule; the columns of MH_SCHEDULE_RUN carry only what is queried.
 *
 * <p>Date: 12/22/2026
 */
@Data
@JsonPropertyOrder({"version"})
public class ScheduleRunParams implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    /** How many launches were tried. */
    public int attempts;

    /** The messages of the last attempt which failed. */
    public List<String> errors = new ArrayList<>();

    /**
     * How many occurrences the record stands for. Those which were due together have one record from the start, and
     * SCHEDULED_ON is the latest of them; the ones skipped or missed after that are added to it.
     */
    public int count = 1;

    /** Epoch millis of the latest occurrence which was added; null when none was. */
    @Nullable public Long lastScheduledOn;

    /** The SourceCode which was launched - known since the launch, a PREFIX is resolved anew by every run. */
    @Nullable public Long sourceCodeId;
    @Nullable public String sourceCodeUid;

    /** Epoch millis of the launch. */
    @Nullable public Long firedOn;

    /** How many Tasks of the ExecContext and of its child ExecContexts ended in ERROR. */
    public int errorTasks;

    /** SKIPPED only: the ExecContexts which held the places, 10 at most. */
    public List<Long> activeExecContextIds = new ArrayList<>();
}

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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

/**
 * An anchor of an ExecContext (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 4, DSL v3): the entry of the line
 * {@code lineCtxId} that carries the anchor name {@code name}. Part of the ExecContext's structure, so every copy of the
 * ExecContext holds the same anchor; resolving it in an ExecContext gives the Task id the entry holds there.
 *
 * <p>Text form: {@code <name>@<lineCtxId>}. A name is a DSL identifier and never holds {@code @}; a ctx holds digits,
 * {@code ,}, {@code |} and {@code #}.
 *
 * <p>Error code prefix: {@code 01.962.} (unique to this class).
 */
public record ExecContextAnchor(String lineCtxId, String name) {

    public static final char SEPARATOR = '@';

    public ExecContextAnchor {
        if (lineCtxId == null || lineCtxId.isBlank()) {
            throw new IllegalArgumentException("01.962.010 an anchor needs a lineCtxId, name " + name);
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("01.962.020 an anchor needs a name, lineCtxId " + lineCtxId);
        }
        if (name.indexOf(SEPARATOR) >= 0 || lineCtxId.indexOf(SEPARATOR) >= 0) {
            throw new IllegalArgumentException("01.962.030 neither the name nor the lineCtxId of an anchor may hold '"
                    + SEPARATOR + "', name " + name + ", lineCtxId " + lineCtxId);
        }
    }

    /** {@code <name>@<lineCtxId>} */
    public String asText() {
        return name + SEPARATOR + lineCtxId;
    }

    public static ExecContextAnchor parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("01.962.040 an anchor's text is null");
        }
        final int i = text.indexOf(SEPARATOR);
        if (i <= 0 || i == text.length() - 1) {
            throw new IllegalArgumentException("01.962.050 not an anchor, expected <name>" + SEPARATOR + "<lineCtxId>, was '" + text + "'");
        }
        return new ExecContextAnchor(text.substring(i + 1), text.substring(0, i));
    }

    @Override
    public String toString() {
        return asText();
    }
}

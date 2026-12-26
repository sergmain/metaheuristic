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

package ai.metaheuristic.ai.dispatcher.execution_gate;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An adaptive limit on how many Tasks using one API key may START per minute (AIMD - additive
 * increase, multiplicative decrease, the way TCP finds a link's capacity).
 *
 * <p>Why starts per minute and not Tasks in flight: what a provider limits is a RATE - input tokens per
 * minute, requests per minute - and it counts a request when the request arrives. A cap on Tasks in
 * flight lets through as many starts as the calls are short: on 2026-12-25 60 cores ran ~26 s calls of
 * ~38k input tokens each, ~140 starts a minute against a limit of 2M input tokens a minute, and 20 cores
 * were still over it. A window of starts also needs no bookkeeping that a lost Task or a restart could
 * leave wrong: a start simply falls out of the window a minute later.
 *
 * <p>The rules, per key:
 * <ul>
 * <li>no limit at all until the provider first pushes back - a key that is never refused is never slowed;</li>
 * <li>a pushback halves the starts of the last window (or the limit, when fewer started than it allows -
 *   the provider refused what actually started), never below 1; the rest of one burst's refusals arrive
 *   within the same minute and are the same pushback, so it acts at most once per window;</li>
 * <li>a full window with no change in which the limit was REACHED raises it by 10%, at least by 1; a limit
 *   nothing reached says nothing about whether a higher one would hold, so it stays.</li>
 * </ul>
 *
 * <p>Pure and in memory: the time is passed in, so the rules are tested directly. A restart forgets
 * every limit, and the first pushback after it finds the rate again.
 *
 * <p>Error code prefix: {@code 01.333.} (unique to this class).
 *
 * @author Sergio Lissner
 * Date: 12/25/2026
 */
@Slf4j
public class ApiThrottle {

    /** Providers limit per minute. */
    public static final long WINDOW_MILLS = 60_000;

    private static final class KeyState {
        /** When each Task of the last window started, oldest first. */
        final ArrayDeque<Long> starts = new ArrayDeque<>();
        /** Starts allowed per window; null until the first pushback. */
        @Nullable Integer limit = null;
        long decreasedOn;
        long changedOn;

        int startsInWindow(long now) {
            final long from = now - WINDOW_MILLS;
            while (!starts.isEmpty() && starts.peekFirst() < from) {
                starts.pollFirst();
            }
            return starts.size();
        }
    }

    private final ConcurrentHashMap<String, KeyState> states = new ConcurrentHashMap<>();

    private KeyState stateOf(String key) {
        return states.computeIfAbsent(key, k -> new KeyState());
    }

    /** May one more Task using this key start now? */
    public boolean admit(String key, long now) {
        final KeyState s = states.get(key);
        if (s == null) {
            return true;
        }
        synchronized (s) {
            return s.limit == null || s.startsInWindow(now) < s.limit;
        }
    }

    /** A Task using this key was given to a Processor. */
    public void started(String key, long now) {
        final KeyState s = stateOf(key);
        synchronized (s) {
            s.startsInWindow(now);
            s.starts.addLast(now);
        }
    }

    /** The provider refused a call made with this key - a rate limit, an overload. */
    public void pushback(String key, long now) {
        final KeyState s = stateOf(key);
        synchronized (s) {
            if (s.limit != null && now - s.decreasedOn < WINDOW_MILLS) {
                return;
            }
            final int started = s.startsInWindow(now);
            final int base = s.limit == null ? started : Math.min(s.limit, started);
            final Integer before = s.limit;
            s.limit = Math.max(1, base / 2);
            s.decreasedOn = now;
            s.changedOn = now;
            log.warn("01.333.010 API key '{}' was pushed back, starts per minute limited to {} (was {}, {} started in the last minute)",
                    key, s.limit, before == null ? "unlimited" : before, started);
        }
    }

    /** A Task using this key finished OK. */
    public void succeeded(String key, long now) {
        final KeyState s = states.get(key);
        if (s == null) {
            return;
        }
        synchronized (s) {
            if (s.limit == null || now - s.changedOn < WINDOW_MILLS || s.startsInWindow(now) < s.limit) {
                return;
            }
            final int before = s.limit;
            s.limit = before + Math.max(1, before / 10);
            s.changedOn = now;
            log.info("01.333.020 API key '{}' held {} starts per minute, raised to {}", key, before, s.limit);
        }
    }

    /** Starts allowed per minute for this key, or null when it isn't limited. */
    @Nullable
    public Integer limit(String key) {
        final KeyState s = states.get(key);
        if (s == null) {
            return null;
        }
        synchronized (s) {
            return s.limit;
        }
    }
}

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
package ai.metaheuristic.aws.storage;

/**
 * Builds hierarchical S3 keys to avoid hot-partitioning on a single prefix.
 *
 * S3 scales request throughput per key prefix; a flat layout like "variables/123456.bin"
 * pins all requests onto one partition. Splitting the zero-padded id into 3-digit segments
 * (mirrors the shape of DirUtils.getPoweredPath used by the on-disk plugin) gives a deep
 * prefix tree that S3 can spread across many partitions.
 *
 * Layout example for id=123456789 under kind="variables":
 *   variables/000/123/456/789/123456789.bin
 *
 * Layout for small ids stays well-distributed because leading zeros still produce
 * distinct prefixes at each level.
 *
 * @author Sergio Lissner
 */
public final class S3KeyUtils {

    public static final String EXT = ".bin";

    /** Top-level prefixes - one per logical storage kind. */
    public static final String KIND_VARIABLE = "variables";
    public static final String KIND_GLOBAL_VARIABLE = "global-variables";
    public static final String KIND_FUNCTION = "functions";
    public static final String KIND_CACHE_VARIABLE = "cache-variables";

    /** 3-digit segments balance prefix depth against key length. */
    private static final int SEGMENT_WIDTH = 3;
    /** Pad to 12 digits = 4 segments. Long.MAX_VALUE has 19 digits; 12 is plenty
     *  for projected scale (10^12 ids = a trillion) without bloating the key. */
    private static final int PAD_WIDTH = 12;

    private S3KeyUtils() {}

    /**
     * Build the full S3 key for a blob.
     *
     * @param kind one of the KIND_* constants
     * @param id   the blob id
     * @return e.g. "variables/000/000/001/234/1234.bin"
     */
    public static String key(String kind, long id) {
        return kind + "/" + prefix(id) + "/" + id + EXT;
    }

    /**
     * Build just the directory-like prefix part (no filename, no trailing slash).
     * Useful for list/delete-by-prefix operations.
     */
    public static String prefix(long id) {
        // pad to PAD_WIDTH, then split into segments of SEGMENT_WIDTH
        String padded = String.format("%0" + PAD_WIDTH + "d", id);
        StringBuilder sb = new StringBuilder(PAD_WIDTH + PAD_WIDTH / SEGMENT_WIDTH);
        for (int i = 0; i < padded.length(); i += SEGMENT_WIDTH) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(padded, i, Math.min(i + SEGMENT_WIDTH, padded.length()));
        }
        return sb.toString();
    }
}

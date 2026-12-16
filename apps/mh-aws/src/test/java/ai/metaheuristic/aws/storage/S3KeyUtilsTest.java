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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-JUnit tests for S3KeyUtils. No Spring context.
 *
 * The point of these tests is to lock down the partition shape: changing it later silently
 * would rewrite where every existing blob lives, which is unrecoverable in production. Each
 * test pins one boundary or invariant.
 *
 * @author Sergio Lissner
 */
@Execution(ExecutionMode.CONCURRENT)
class S3KeyUtilsTest {

    // --- prefix(id) -------------------------------------------------------------------------

    @Test
    void test_prefix_smallId_padsToFourSegments() {
        // id=1 must still produce four full segments so the lowest IDs don't all collapse to
        // one prefix partition. Without padding, prefix("1") would be just "1" and a million
        // small IDs would hammer one S3 partition.
        assertEquals("000/000/000/001", S3KeyUtils.prefix(1L));
    }

    @Test
    void test_prefix_zero_yieldsAllZeros() {
        assertEquals("000/000/000/000", S3KeyUtils.prefix(0L));
    }

    @Test
    void test_prefix_threeDigitBoundary_999() {
        assertEquals("000/000/000/999", S3KeyUtils.prefix(999L));
    }

    @Test
    void test_prefix_threeDigitBoundary_1000() {
        // 1000 flips the third-from-right segment from "000" to "001"
        assertEquals("000/000/001/000", S3KeyUtils.prefix(1000L));
    }

    @Test
    void test_prefix_typicalSixDigitId() {
        // 123456 -> padded "000000123456" -> "000/000/123/456"
        assertEquals("000/000/123/456", S3KeyUtils.prefix(123_456L));
    }

    @Test
    void test_prefix_nineDigitId() {
        // 123_456_789 -> padded "000123456789" -> "000/123/456/789"
        assertEquals("000/123/456/789", S3KeyUtils.prefix(123_456_789L));
    }

    @Test
    void test_prefix_maxTwelveDigitId_packsAllSegments() {
        // exactly fills the 12-digit pad width with no leading zeros
        assertEquals("999/999/999/999", S3KeyUtils.prefix(999_999_999_999L));
    }

    @Test
    void test_prefix_beyondPadWidth_doesNotTruncate() {
        // 13-digit id: %012d doesn't truncate, so the first segment grows beyond 3 chars.
        // Locking down current behavior - if it ever changes, the partitioning of any
        // already-stored blob with id>=10^12 would shift, which is unrecoverable.
        // 1_234_567_890_123 -> "1234567890123" -> chunks of 3 from left: "123","456","789","012","3"
        assertEquals("123/456/789/012/3", S3KeyUtils.prefix(1_234_567_890_123L));
    }

    // --- key(kind, id) ----------------------------------------------------------------------

    @Test
    void test_key_shape_kindAndExtension() {
        String k = S3KeyUtils.key(S3KeyUtils.KIND_VARIABLE, 123_456L);
        assertEquals("variables/000/000/123/456/123456.bin", k);
    }

    @Test
    void test_key_includesIdAsLeafFilename() {
        // The leaf filename must contain the raw id (not padded) so the key is human-readable
        // and matches the disk-plugin convention ({id}.bin).
        String k = S3KeyUtils.key(S3KeyUtils.KIND_VARIABLE, 42L);
        assertTrue(k.endsWith("/42" + S3KeyUtils.EXT), "expected leaf '42.bin', got: " + k);
    }

    @Test
    void test_key_usesPrefixVerbatim() {
        // Sanity: the prefix portion of key(...) must equal prefix(id) exactly. If these ever
        // diverge, the two methods would disagree on where a blob lives.
        long id = 987_654L;
        String key = S3KeyUtils.key(S3KeyUtils.KIND_FUNCTION, id);
        String expectedMiddle = "/" + S3KeyUtils.prefix(id) + "/";
        assertTrue(key.contains(expectedMiddle),
                "key='" + key + "' must contain prefix portion '" + expectedMiddle + "'");
    }

    // --- KIND_* constants route correctly ---------------------------------------------------

    @Test
    void test_key_kindVariable() {
        assertTrue(S3KeyUtils.key(S3KeyUtils.KIND_VARIABLE, 1L).startsWith("variables/"));
    }

    @Test
    void test_key_kindGlobalVariable() {
        assertTrue(S3KeyUtils.key(S3KeyUtils.KIND_GLOBAL_VARIABLE, 1L).startsWith("global-variables/"));
    }

    @Test
    void test_key_kindFunction() {
        assertTrue(S3KeyUtils.key(S3KeyUtils.KIND_FUNCTION, 1L).startsWith("functions/"));
    }

    @Test
    void test_key_kindCacheVariable() {
        assertTrue(S3KeyUtils.key(S3KeyUtils.KIND_CACHE_VARIABLE, 1L).startsWith("cache-variables/"));
    }

    // --- distinct IDs land on distinct prefixes (the whole point of the scheme) ------------

    @Test
    void test_prefix_distinctIdsProduceDistinctPrefixes_forSmallRange() {
        // Spot-check: even for sequential IDs the rightmost segment differs, so consecutive
        // writes don't all hit the same S3 partition.
        String a = S3KeyUtils.prefix(100L);
        String b = S3KeyUtils.prefix(101L);
        String c = S3KeyUtils.prefix(102L);
        assertTrue(!a.equals(b) && !b.equals(c) && !a.equals(c),
                "expected three distinct prefixes, got: " + a + ", " + b + ", " + c);
    }
}

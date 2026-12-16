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

package ai.metaheuristic.aws.threea;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - the one form of an IAM role in MH: an assumed-role ARN of STS becomes its role, any other caller
 * is no role; a role ARN of a mapping loses its path.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamArnsTest {

    @Test
    public void test_anAssumedRoleBecomesItsRole() {
        assertEquals("arn:aws:iam::079000000020:role/mh-processor",
                IamArns.roleOfCaller("arn:aws:sts::079000000020:assumed-role/mh-processor/1f2e3d4c5b6a"));
        assertEquals("arn:aws:iam::079000000020:role/mh.admin@x=y,z+w",
                IamArns.roleOfCaller(" arn:aws:sts::079000000020:assumed-role/mh.admin@x=y,z+w/sergio@079.test "));
    }

    @Test
    public void test_thePartitionIsKept() {
        assertEquals("arn:aws-us-gov:iam::079000000020:role/r", IamArns.roleOfCaller("arn:aws-us-gov:sts::079000000020:assumed-role/r/s1"));
        assertEquals("arn:aws-cn:iam::079000000020:role/r", IamArns.roleOfCaller("arn:aws-cn:sts::079000000020:assumed-role/r/s1"));
    }

    @Test
    public void test_otherCallersAreNoRole() {
        for (String caller : List.of(
                "arn:aws:iam::079000000020:user/bob",
                "arn:aws:iam::079000000020:root",
                "arn:aws:sts::079000000020:federated-user/bob",
                "arn:aws:iam::079000000020:role/mh-processor",
                "arn:aws:sts::79000000020:assumed-role/mh-processor/s1",
                "arn:aws:sts::079000000020:assumed-role/mh-processor",
                "arn:other:sts::079000000020:assumed-role/mh-processor/s1",
                "garbage")) {
            assertNull(IamArns.roleOfCaller(caller), caller);
        }
    }

    @Test
    public void test_aRoleArnLosesItsPath() {
        assertEquals("arn:aws:iam::079000000020:role/mh-admin", IamArns.normalizedRole("arn:aws:iam::079000000020:role/mh-admin"));
        assertEquals("arn:aws:iam::079000000020:role/mh-admin", IamArns.normalizedRole("arn:aws:iam::079000000020:role/service-role/x/mh-admin"));
        assertEquals("arn:aws:iam::079000000020:role/mh-admin", IamArns.normalizedRole("  arn:aws:iam::079000000020:role/mh-admin\n"));
    }

    @Test
    public void test_otherArnsAreNoRoleArn() {
        for (String arn : List.of(
                "arn:aws:iam::079000000020:user/bob",
                "arn:aws:sts::079000000020:assumed-role/mh-processor/s1",
                "arn:aws:iam::079000000020:role/",
                "arn:aws:iam:us-east-1:079000000020:role/r",
                "mh-processor")) {
            assertNull(IamArns.normalizedRole(arn), arn);
        }
    }
}

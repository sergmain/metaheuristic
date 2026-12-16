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

/**
 * plan 079: the {@code aws} implementation of MH's 3A SPI.
 *
 * <p>People (Phase 19) sign in through {@code mh-3a-sso}, unchanged: IAM Identity Center is one more SAML 2.0 identity
 * provider - its customer-managed SAML 2.0 application (an organization instance of Identity Center only) is created
 * by the customer's administrator with MH's ACS URL and entity ID, and its metadata reaches MH through the bootstrap
 * ({@code mh.3a.bootstrap.sso}) or the management API. Its {@code groups} attribute, mapped to {@code ${user:groups}},
 * carries Identity Store group IDs; they are mapped to MH companies like any group value. Nothing here wires SSO:
 * {@code mh-3a-sso}'s auto-configuration does, once the AWS assembly puts both modules on the classpath. The set-up
 * steps are in {@code metaheuristic-assets/aws-deployment/DETAILS.md}.
 *
 * <p>Machines (Phase 20) sign in through IAM, and the audit goes to stdout as JSON lines (Phase 21) - both live in this
 * package.
 */
@NullMarked
package ai.metaheuristic.aws.threea;

import org.jspecify.annotations.NullMarked;

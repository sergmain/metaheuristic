--  Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
--
--  This program is free software: you can redistribute it and/or modify
--  it under the terms of the GNU General Public License as published by
--  the Free Software Foundation, version 3 of the License.
--
--  This program is distributed in the hope that it will be useful,
--  but WITHOUT ANY WARRANTY; without even the implied warranty of
--  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
--  GNU General Public License for more details.
--
--  You should have received a copy of the GNU General Public License
--  along with this program.  If not, see <https://www.gnu.org/licenses/>.

-- plan 079, Phase 6: moved verbatim from 00010-MySQL-Initial-revision.sql

-- Seed: 'rest_user' - envelope + first revision
insert into mh_account
(id, version, COMPANY_ID, is_acc_not_expired, is_not_locked, is_cred_not_expired, is_enabled, USERNAME, PASSWORD, ROLES, CREATED_ON, IS_DELETED, HEAD_REVISION_ID)
VALUES
(1, 0, 1, true, true, true, true, 'rest_user',
 '$2a$10$jaQkP.gqwgenn.xKtjWIbeP4X.LDJx92FKaQ9VfrN2jgdOUTPTMIu',
 'ROLE_ASSET_REST_ACCESS, ROLE_SERVER_REST_ACCESS',
 UNIX_TIMESTAMP() * 1000, false, null);

insert into mh_account_revision
(id, version, ACCOUNT_ID, REVISION, PUBLIC_NAME, UPDATED_ON, IS_DELETED, CREATED_ON)
VALUES
(1, 0, 1, 1, 'Rest user', UNIX_TIMESTAMP() * 1000, false, UNIX_TIMESTAMP() * 1000);

update mh_account set HEAD_REVISION_ID = 1 where ID = 1;

-- Seed: 'qqq' - envelope + first revision
insert into mh_account
(id, version, COMPANY_ID, is_acc_not_expired, is_not_locked, is_cred_not_expired, is_enabled, USERNAME, PASSWORD, ROLES, CREATED_ON, IS_DELETED, HEAD_REVISION_ID)
VALUES
(2, 0, 2, true, true, true, true, 'qqq',
 '$2a$10$jaQkP.gqwgenn.xKtjWIbeP4X.LDJx92FKaQ9VfrN2jgdOUTPTMIu',
 'ROLE_ADMIN',
 UNIX_TIMESTAMP() * 1000, false, null);

insert into mh_account_revision
(id, version, ACCOUNT_ID, REVISION, PUBLIC_NAME, UPDATED_ON, IS_DELETED, CREATED_ON)
VALUES
(2, 0, 2, 1, 'admin for company #1', UNIX_TIMESTAMP() * 1000, false, UNIX_TIMESTAMP() * 1000);

update mh_account set HEAD_REVISION_ID = 2 where ID = 2;

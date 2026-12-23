-- ===============  DO NOT UPDATE THIS COPYRIGHT =========================
--  Metaheuristic, Copyright (C) 2017-2024, Innovation platforms, LLC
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

-- Plan 079, Phase 6: the seeds of the password accounts 'rest_user' and 'qqq' (their envelopes, first revisions and
-- HEAD_REVISION_ID updates) moved to the DML-only changelog
-- apps/metaheuristic-cli/src/main/resources/database/self-hosted/self-hosted-changelog.yaml, which only the self-hosted
-- assembly (and srv's tests) list. No schema change, so no update script: a database that has the rows keeps them.

-- Plan 079, Phase 8: external accounts (MH_ACCOUNT.PASSWORD nullable, EXT_SUBJECT, EXT_PROVIDER_ID, unique on
-- EXT_SUBJECT + COMPANY_ID) and the SSO tables MH_SSO_PROVIDER, MH_SSO_GROUP_MAPPING. Additive; a PostgreSQL database is
-- brought here once by java/legal/sql/update-postgresql/sql-026-26-12-15.sql (doc-processing-angular).

-- Plan 079, Phase 20: MH_IAM_ROLE_MAPPING - an IAM role -> (company, roles) for machines on AWS. Additive; a PostgreSQL
-- database is brought here once by java/legal/sql/update-postgresql/sql-027-26-12-15.sql (doc-processing-angular).


-- !!!!! names of tables must be in lower case !!!!!!

create table mh_ids
(
    ID int unsigned NOT NULL PRIMARY KEY,
    STUB varchar(1) null
);

CREATE TABLE mh_function_execution_time
(
    ID                  INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    CREATED_ON          bigint not null,
    FUNCTION_TYPE       VARCHAR(50) NOT NULL,
    KEY_SHA256_LENGTH   VARCHAR(100) NOT NULL,
    KEY_VALUE           VARCHAR(512) NOT NULL,
    PARAMS              MEDIUMTEXT null
);

CREATE UNIQUE INDEX mh_function_execution_time_key_sha256_length_unq_idx
    ON mh_function_execution_time (KEY_SHA256_LENGTH);

CREATE INDEX mh_function_execution_time_function_type_idx
    ON mh_function_execution_time (FUNCTION_TYPE);

CREATE TABLE mh_cache_process
(
    ID                  INT(10) NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             NUMERIC(5, 0)  NOT NULL,
    CREATED_ON          bigint not null,
    FUNCTION_CODE       VARCHAR(100) NOT NULL,
    KEY_SHA256_LENGTH   VARCHAR(100) NOT NULL,
    KEY_VALUE           VARCHAR(512) NOT NULL
);

CREATE UNIQUE INDEX mh_cache_process_key_sha256_length_unq_idx
    ON mh_cache_process (KEY_SHA256_LENGTH);

CREATE INDEX mh_cache_process_function_code_idx
    ON mh_cache_process (FUNCTION_CODE);

CREATE TABLE mh_cache_variable
(
    ID                  INT(10) NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             NUMERIC(5, 0)  NOT NULL,
    CACHE_PROCESS_ID    INT UNSIGNED    not null,
    VARIABLE_NAME       VARCHAR(250) NOT NULL,
    CREATED_ON          bigint not null,
    VARIABLE_BLOB_ID    NUMERIC(10),
    IS_NULLIFIED        BOOLEAN not null default false
);

CREATE INDEX mh_cache_variable_cache_function_id_idx
    ON mh_cache_variable (CACHE_PROCESS_ID);

create table mh_gen_ids
(
    SEQUENCE_NAME       varchar(50) not null,
    SEQUENCE_NEXT_VALUE NUMERIC(10, 0)  NOT NULL
);

CREATE UNIQUE INDEX mh_gen_ids_sequence_name_unq_idx
    ON mh_gen_ids (SEQUENCE_NAME);

CREATE TABLE mh_dispatcher
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    CODE            VARCHAR(50)   NOT NULL,
    PARAMS          MEDIUMTEXT not null
);

CREATE UNIQUE INDEX mh_dispatcher_code_unq_idx
    ON mh_dispatcher (CODE);

CREATE TABLE mh_company
(
    ID                INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION           INT UNSIGNED   NOT NULL,
    UNIQUE_ID         INT UNSIGNED   NOT NULL,
    IS_DELETED        BOOLEAN        NOT NULL DEFAULT FALSE,
    HEAD_REVISION_ID  INT UNSIGNED
);

CREATE UNIQUE INDEX mh_company_unique_id_unq_idx
    ON mh_company (UNIQUE_ID);

CREATE INDEX mh_company_head_revision_id_idx
    ON mh_company (HEAD_REVISION_ID);

CREATE TABLE mh_company_revision
(
    ID          INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION     INT UNSIGNED   NOT NULL,
    COMPANY_ID  INT UNSIGNED   NOT NULL,
    REVISION    INT UNSIGNED   NOT NULL,
    NAME        VARCHAR(50)    NOT NULL,
    PARAMS      MEDIUMTEXT,
    IS_DELETED  BOOLEAN        NOT NULL DEFAULT FALSE,
    CREATED_ON  bigint         NOT NULL
);

CREATE UNIQUE INDEX mh_company_revision_company_id_revision_unq_idx
    ON mh_company_revision (COMPANY_ID, REVISION);

CREATE INDEX mh_company_revision_company_id_idx
    ON mh_company_revision (COMPANY_ID);

-- Seed: 'Management company' — envelope + first revision
insert into mh_company
(id, version, UNIQUE_ID, IS_DELETED, HEAD_REVISION_ID)
VALUES
(1, 0, 1, false, null);

insert into mh_company_revision
(id, version, COMPANY_ID, REVISION, NAME, PARAMS, IS_DELETED, CREATED_ON)
VALUES
(1, 0, 1, 1, 'Management company', '', false, UNIX_TIMESTAMP() * 1000);

update mh_company set HEAD_REVISION_ID = 1 where ID = 1;

-- Seed: 'Company #1' (UNIQUE_ID=2) - envelope + first revision
insert into mh_company
(id, version, UNIQUE_ID, IS_DELETED, HEAD_REVISION_ID)
VALUES
(2, 0, 2, false, null);

insert into mh_company_revision
(id, version, COMPANY_ID, REVISION, NAME, PARAMS, IS_DELETED, CREATED_ON)
VALUES
(2, 0, 2, 1, 'Company #1', '', false, UNIX_TIMESTAMP() * 1000);

update mh_company set HEAD_REVISION_ID = 2 where ID = 2;

-- !!! this insert must be executed after creating the management company immediately;

insert mh_gen_ids
(SEQUENCE_NAME, SEQUENCE_NEXT_VALUE)
select 'mh_ids', max(UNIQUE_ID) from mh_company;

create table mh_account
(
    ID                  INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION             INT UNSIGNED   NOT NULL,
    COMPANY_ID          INT UNSIGNED   NOT NULL,
    USERNAME            varchar(50)    NOT NULL,
    PASSWORD            varchar(100),          -- plan 079: NULL for an external account (no local password)
    ROLES               varchar(100),
    is_acc_not_expired  BOOLEAN        not null default true,
    is_not_locked       BOOLEAN        not null default false,
    is_cred_not_expired BOOLEAN        not null default false,
    is_enabled          BOOLEAN        not null default false,
    CREATED_ON          bigint         not null,
    IS_DELETED          BOOLEAN        NOT NULL DEFAULT FALSE,
    HEAD_REVISION_ID    INT UNSIGNED,
    -- Which mechanism owns this account's ROLE SET; NULL = ordinary human
    -- administration. Values are the names of RoleManager constants.
    -- Locks ROLES only -- never IS_ENABLED, because disabling an account is
    -- the revocation lever and locking that would leave an operator with no
    -- way to shut a mechanism-owned account down without a redeploy.
    MANAGED_BY          varchar(50),
    EXT_SUBJECT         varchar(512),          -- plan 079: NameID (sso) or role ARN (iam) of an external account
    EXT_PROVIDER_ID     INT UNSIGNED           -- plan 079: mh_sso_provider.ID of the last SSO sign-in
);

CREATE INDEX mh_account_company_id_idx
    ON mh_account (COMPANY_ID);

CREATE UNIQUE INDEX mh_account_username_unq_idx
    ON mh_account (USERNAME);

CREATE INDEX mh_account_head_revision_id_idx
    ON mh_account (HEAD_REVISION_ID);

-- plan 079: one external account per (subject, company); NULL subjects (local accounts) never collide
CREATE UNIQUE INDEX mh_account_ext_subject_company_unq_idx ON mh_account (EXT_SUBJECT, COMPANY_ID);

CREATE TABLE mh_account_revision
(
    ID            INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION       INT UNSIGNED   NOT NULL,
    ACCOUNT_ID    INT UNSIGNED   NOT NULL,
    REVISION      INT UNSIGNED   NOT NULL,
    PUBLIC_NAME   varchar(100)   NOT NULL,
    MAIL_ADDRESS  varchar(100),
    PHONE         varchar(100),
    PHONE_AS_STR  varchar(100),
    UPDATED_ON    bigint         NOT NULL,
    SECRET_KEY    varchar(25),
    TWO_FA        BOOLEAN        NOT NULL DEFAULT FALSE,
    PARAMS        MEDIUMTEXT,
    IS_DELETED    BOOLEAN        NOT NULL DEFAULT FALSE,
    CREATED_ON    bigint         NOT NULL
);

CREATE UNIQUE INDEX mh_account_revision_account_id_revision_unq_idx
    ON mh_account_revision (ACCOUNT_ID, REVISION);

CREATE INDEX mh_account_revision_account_id_idx
    ON mh_account_revision (ACCOUNT_ID);

-- plan 079: the SSO identity providers - global, managed by the management company; disabled, never removed
create table mh_sso_provider
(
    ID                  INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION             INT UNSIGNED   NOT NULL,
    ENTITY_ID           varchar(512)   NOT NULL,
    DISPLAY_NAME        varchar(250)   NOT NULL,
    METADATA_XML        MEDIUMTEXT     NOT NULL,
    ALLOWED_DOMAINS     varchar(1024)  NOT NULL,   -- comma-separated, at least one
    IS_ENABLED          BOOLEAN        NOT NULL default true,
    CREATED_ON          bigint         NOT NULL,
    UPDATED_ON          bigint         NOT NULL
);
CREATE UNIQUE INDEX mh_sso_provider_entity_id_unq_idx ON mh_sso_provider (ENTITY_ID);

-- plan 079: (provider, group value as the provider sends it) -> (MH company UNIQUE_ID, roles)
create table mh_sso_group_mapping
(
    ID                  INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION             INT UNSIGNED   NOT NULL,
    PROVIDER_ID         INT UNSIGNED   NOT NULL,   -- mh_sso_provider.ID
    GROUP_VALUE         varchar(250)   NOT NULL,   -- as the provider sends it
    COMPANY_ID          INT UNSIGNED   NOT NULL,   -- mh_company.UNIQUE_ID
    ROLES               varchar(250)   NOT NULL,
    CREATED_ON          bigint         NOT NULL
);
CREATE UNIQUE INDEX mh_sso_group_mapping_unq_idx ON mh_sso_group_mapping (PROVIDER_ID, GROUP_VALUE, COMPANY_ID);

-- plan 079: an IAM role, as STS's GetCallerIdentity names it once normalized -> (MH company UNIQUE_ID, roles)
create table mh_iam_role_mapping
(
    ID                  INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION             INT UNSIGNED   NOT NULL,
    ROLE_ARN            varchar(512)   NOT NULL,   -- arn:aws:iam::<account>:role/<name>
    COMPANY_ID          INT UNSIGNED   NOT NULL,   -- mh_company.UNIQUE_ID
    ROLES               varchar(250)   NOT NULL,
    CREATED_ON          bigint         NOT NULL
);
CREATE UNIQUE INDEX mh_iam_role_mapping_unq_idx ON mh_iam_role_mapping (ROLE_ARN, COMPANY_ID);

CREATE TABLE mh_processor
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    UPDATED_ON      bigint not null,
    IP              VARCHAR(30),
    DESCRIPTION     VARCHAR(250),
    STATUS          LONGTEXT NOT NULL
);

CREATE TABLE mh_processor_core
(
    ID              INT UNSIGNED NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED NOT NULL,
    PROCESSOR_ID    INT UNSIGNED NOT NULL,
    UPDATED_ON      bigint not null,
    CORE_CODE       VARCHAR(20),
    DESCRIPTION     VARCHAR(250),
    STATUS          LONGTEXT NOT NULL
);

CREATE INDEX mh_processor_core_processor_id_idx
    ON mh_processor_core (PROCESSOR_ID);

CREATE TABLE mh_log_data
(
  ID          INT(10) NOT NULL AUTO_INCREMENT  PRIMARY KEY,
  REF_ID      NUMERIC(10, 0) NOT NULL,
  VERSION     NUMERIC(5, 0)  NOT NULL,
  UPDATE_TS   TIMESTAMP NOT NULL ON UPDATE CURRENT_TIMESTAMP default CURRENT_TIMESTAMP,
  LOG_TYPE    NUMERIC(5, 0)  NOT NULL,
  LOG_DATA    MEDIUMTEXT not null
);

CREATE TABLE mh_variable
(
    ID                  INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    IS_INITED           BOOLEAN not null default false,
    IS_NULLIFIED        BOOLEAN not null default false,
    NAME                VARCHAR(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin not null,
    TASK_CONTEXT_ID     VARCHAR(250) not null,
    EXEC_CONTEXT_ID     NUMERIC(10, 0) not null,
    VARIABLE_BLOB_ID    NUMERIC(10),
    UPLOAD_TS           TIMESTAMP NOT NULL ON UPDATE CURRENT_TIMESTAMP default CURRENT_TIMESTAMP,
    FILENAME            VARCHAR(150),
    PARAMS              VARCHAR(250) not null
);

CREATE INDEX mh_variable_exec_context_id_idx
  ON mh_variable (EXEC_CONTEXT_ID);

# No need to create this index in mysql because there is already mh_variable_name_all_context_ids_unq_idx
# which contains 'name' field
# CREATE INDEX mh_variable_name_idx
#     ON mh_variable (NAME);

CREATE UNIQUE INDEX mh_variable_name_all_context_ids_unq_idx
    ON mh_variable (NAME, TASK_CONTEXT_ID, EXEC_CONTEXT_ID);

CREATE INDEX mh_variable_variable_blob_id_unq_idx
    ON mh_variable (VARIABLE_BLOB_ID);

CREATE TABLE mh_variable_blob
(
    ID                  INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    DATA                LONGBLOB,
    IS_MATERIALIZED     BOOLEAN         not null default false,
    KIND                VARCHAR(20)     not null default 'MH'
);

-- its name is VARIABLE_GLOBAL, not GLOBAL_VARIABLE because I want these tables to be in the same spot in scheme;

CREATE TABLE mh_variable_global
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    NAME            VARCHAR(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin not null,
    UPLOAD_TS       TIMESTAMP NOT NULL ON UPDATE CURRENT_TIMESTAMP default CURRENT_TIMESTAMP,
    VARIABLE_BLOB_ID NUMERIC(10),
    FILENAME        VARCHAR(150),
    PARAMS          MEDIUMTEXT not null
);

CREATE UNIQUE INDEX mh_variable_global_name_unq_idx
    ON mh_variable_global (NAME);

CREATE TABLE mh_experiment
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    EXEC_CONTEXT_ID  NUMERIC(10, 0),
    CODE            VARCHAR(255)   NOT NULL,
    PARAMS          MEDIUMTEXT not null
);

CREATE UNIQUE INDEX mh_experiment_exec_context_id_unq_idx
  ON mh_experiment (EXEC_CONTEXT_ID);

CREATE UNIQUE INDEX mh_experiment_code_unq_idx
  ON mh_experiment (CODE);

CREATE TABLE mh_series
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    NAME            VARCHAR(255)    NOT NULL,
    PARAMS          MEDIUMTEXT      not null
);

CREATE UNIQUE INDEX mh_series_name_unq_idx
    ON mh_series (NAME);

CREATE TABLE mh_task
(
    ID                          INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                     INT UNSIGNED    NOT NULL,
    PARAMS                      MEDIUMTEXT not null,
    CORE_ID                     NUMERIC(10, 0),
    ASSIGNED_ON                 bigint,
    UPDATED_ON                  bigint,
    COMPLETED_ON                bigint,
    IS_COMPLETED                tinyint    not null default 0,
    FUNCTION_EXEC_RESULTS       MEDIUMTEXT,
    EXEC_CONTEXT_ID             NUMERIC(10, 0)   NOT NULL,
    EXEC_STATE                  tinyint    not null default 0,
    IS_RESULT_RECEIVED          tinyint    not null default 0,
    RESULT_RESOURCE_SCHEDULED_ON bigint,
    ACCESS_BY_PROCESSOR_ON      bigint
);

CREATE INDEX mh_task_core_id_idx
    ON mh_task (CORE_ID);

-- TaskRepository.findExecStateByCoreId (core_id + exec_state) - without it the core's whole Task history is read
CREATE INDEX mh_task_core_id_exec_state_idx
    ON mh_task (CORE_ID, EXEC_STATE);

CREATE INDEX mh_task_exec_context_id_idx
    ON mh_task (EXEC_CONTEXT_ID);

CREATE TABLE mh_function
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    FUNCTION_CODE   VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin not null,
    FUNCTION_TYPE   VARCHAR(50) not null,
    PARAMS          MEDIUMTEXT not null,
    VARIABLE_BLOB_ID NUMERIC(10)
);

CREATE UNIQUE INDEX mh_function_function_code_unq_idx
    ON mh_function (FUNCTION_CODE);

CREATE INDEX mh_function_function_type_idx
    ON mh_function (FUNCTION_TYPE);

CREATE TABLE mh_source_code
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    not null,
    UID             varchar(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    CREATED_ON      bigint NOT NULL,
    PARAMS          TEXT not null,
    IS_VALID        BOOLEAN not null default false,
    LATCH           varchar(50),
    SC_TYPE         varchar(50)
);

CREATE INDEX mh_source_code_company_id_idx
    ON mh_source_code (COMPANY_ID);

CREATE UNIQUE INDEX mh_source_code_uid_unq_idx
    ON mh_source_code (UID);

CREATE TABLE mh_exec_context
(
    ID                      INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                 INT UNSIGNED    NOT NULL,
    SOURCE_CODE_ID          INT UNSIGNED    NOT NULL,
    COMPANY_ID              INT UNSIGNED    NOT NULL,
    ACCOUNT_ID              INT UNSIGNED    NOT NULL,
    CREATED_ON              bigint NOT NULL,
    COMPLETED_ON            bigint,
    PARAMS                  LONGTEXT NOT NULL,
    IS_VALID                BOOLEAN  default false not null,
    STATE                   smallint not null default 0,
    ROOT_EXEC_CONTEXT_ID    INT UNSIGNED,
    LATCH                   varchar(50)
);

CREATE INDEX mh_exec_context_state_idx
    ON mh_exec_context (STATE);

CREATE INDEX mh_exec_context_id_source_code_id_idx
    ON mh_exec_context (ID, SOURCE_CODE_ID);

CREATE INDEX mh_exec_context_root_exec_context_id_idx
    ON mh_exec_context (ROOT_EXEC_CONTEXT_ID);

# 041 ExecContext segments: one record per grafted line (with its nested subtree) plus the root segment
# 076: the record keeps only the tries of its Tasks (PARAMS); the lines and STRUCTURE_HASH are in
# mh_exec_context_segment_graph, the states in mh_exec_context_segment_task_state, the variable states in
# mh_exec_context_segment_variable_state
CREATE TABLE mh_exec_context_segment
(
    ID                  bigint          NOT NULL PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    EXEC_CONTEXT_ID     INT UNSIGNED    NOT NULL,
    LINE_CTX_ID         VARCHAR(250)    NOT NULL,
    FORK_TASK_ID        INT UNSIGNED    default NULL,
    CREATED_ON          bigint not null,
    PARAMS              LONGTEXT NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_ec_line_ctx_unq_idx
    ON mh_exec_context_segment (EXEC_CONTEXT_ID, LINE_CTX_ID);

CREATE INDEX mh_exec_context_segment_ec_fork_idx
    ON mh_exec_context_segment (EXEC_CONTEXT_ID, FORK_TASK_ID);

# ID is assigned: the writer allocates it from mh_ids (ExecContextSegmentIdService) before building the row, so
# LINE_CTX_ID (seed + id, decision 10) is in the one INSERT.

# 076 ExecContext segment parts: the graph (lines) of one segment; one record per segment
CREATE TABLE mh_exec_context_segment_graph
(
    ID                          INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                     INT UNSIGNED    NOT NULL,
    EXEC_CONTEXT_SEGMENT_ID     bigint          NOT NULL,
    EXEC_CONTEXT_ID             INT UNSIGNED    NOT NULL,
    STRUCTURE_HASH              VARCHAR(64)     NOT NULL,
    PARAMS                      LONGTEXT NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_graph_seg_unq_idx
    ON mh_exec_context_segment_graph (EXEC_CONTEXT_SEGMENT_ID);

CREATE INDEX mh_exec_context_segment_graph_ec_idx
    ON mh_exec_context_segment_graph (EXEC_CONTEXT_ID);

# 076 ExecContext segment parts: the exec states of one segment's Tasks; one record per segment
CREATE TABLE mh_exec_context_segment_task_state
(
    ID                          INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                     INT UNSIGNED    NOT NULL,
    EXEC_CONTEXT_SEGMENT_ID     bigint          NOT NULL,
    EXEC_CONTEXT_ID             INT UNSIGNED    NOT NULL,
    PARAMS                      LONGTEXT NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_task_state_seg_unq_idx
    ON mh_exec_context_segment_task_state (EXEC_CONTEXT_SEGMENT_ID);

CREATE INDEX mh_exec_context_segment_task_state_ec_idx
    ON mh_exec_context_segment_task_state (EXEC_CONTEXT_ID);

# 076 ExecContext segment parts: the variable-state entries of one segment's Tasks; one record per segment
CREATE TABLE mh_exec_context_segment_variable_state
(
    ID                          INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                     INT UNSIGNED    NOT NULL,
    EXEC_CONTEXT_SEGMENT_ID     bigint          NOT NULL,
    EXEC_CONTEXT_ID             INT UNSIGNED    NOT NULL,
    PARAMS                      LONGTEXT NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_variable_state_seg_unq_idx
    ON mh_exec_context_segment_variable_state (EXEC_CONTEXT_SEGMENT_ID);

CREATE INDEX mh_exec_context_segment_variable_state_ec_idx
    ON mh_exec_context_segment_variable_state (EXEC_CONTEXT_ID);

# 041 ExecContext segments: one record per join vertex
CREATE TABLE mh_exec_context_join
(
    ID                  INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    EXEC_CONTEXT_ID     INT UNSIGNED    NOT NULL,
    JOIN_TASK_ID        INT UNSIGNED    NOT NULL,
    LINES_REGISTERED    INT             NOT NULL DEFAULT 0,
    LINES_FINISHED      INT             NOT NULL DEFAULT 0,
    LINES_DEAD          INT             NOT NULL DEFAULT 0,
    IS_CLOSED           BOOLEAN         NOT NULL DEFAULT FALSE,
    CREATED_ON          bigint not null
);

CREATE UNIQUE INDEX mh_exec_context_join_ec_join_task_unq_idx
    ON mh_exec_context_join (EXEC_CONTEXT_ID, JOIN_TASK_ID);

CREATE TABLE mh_experiment_result
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    NAME          VARCHAR(50)   NOT NULL,
    DESCRIPTION   VARCHAR(250)  NOT NULL,
    CODE          VARCHAR(50)   NOT NULL,
    CREATED_ON    bigint not null,
    EXPERIMENT    LONGTEXT NOT NULL
);

CREATE TABLE mh_experiment_task
(
    ID                      INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                 INT UNSIGNED    NOT NULL,
    EXPERIMENT_RESULT_ID    NUMERIC(10, 0)   NOT NULL,
    TASK_ID                 NUMERIC(10, 0)   NOT NULL,
    PARAMS                  MEDIUMTEXT not null
);

CREATE INDEX mh_experiment_task_experiment_result_id_idx
    ON mh_experiment_task (EXPERIMENT_RESULT_ID);

CREATE UNIQUE INDEX mh_experiment_task_experiment_result_id_task_id_unq_idx
    ON mh_experiment_task (EXPERIMENT_RESULT_ID, TASK_ID);

create table mh_batch
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    SOURCE_CODE_ID         NUMERIC(10, 0) NOT NULL,
    EXEC_CONTEXT_ID     NUMERIC(10, 0),
    DATA_ID         NUMERIC(10, 0),
    CREATED_ON      bigint         NOT NULL,
    EXEC_STATE      tinyint    not null default 0,
    PARAMS          MEDIUMTEXT,
    IS_DELETED      BOOLEAN not null default false
);

CREATE INDEX mh_batch_exec_context_id_idx
    ON mh_batch (EXEC_CONTEXT_ID);

CREATE INDEX mh_batch_company_id_idx
    ON mh_batch (COMPANY_ID);

CREATE INDEX mh_batch_exec_state_idx
    ON mh_batch (EXEC_STATE);

create table mh_heuristic
(
    ID                      INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                 INT UNSIGNED    NOT NULL,
    COMPANY_ID              INT UNSIGNED    NOT NULL,
    CREATED_ON              bigint NOT NULL,
    PARAMS                  LONGTEXT NOT NULL,
    IS_DELETED              BOOLEAN not null default false
);

create table mh_evaluation
(
    ID                      INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                 INT UNSIGNED    NOT NULL,
    HEURISTIC_ID            INT UNSIGNED    NOT NULL,
    CREATED_ON              bigint NOT NULL,
    PARAMS                  LONGTEXT NOT NULL,
    IS_DELETED              BOOLEAN not null default false
);

CREATE TABLE mh_event
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    -- company_id can be null
    COMPANY_ID      INT UNSIGNED,
    CREATED_ON      BIGINT UNSIGNED NOT NULL,
    -- ###idea### why???
    PERIOD          INT UNSIGNED    not null,
    EVENT           VARCHAR(50)     not null,
    PARAMS          MEDIUMTEXT      not null
);

CREATE INDEX mh_event_period_idx
    ON mh_event (PERIOD);


/*
stub for future implementation when there will be tons of records for synchronizing
CREATE TABLE mh_replication
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    RESOURCE        VARCHAR(10) not null,
    PAGE            INT UNSIGNED not null,
    LAST_UPDATED_ON bigint not null
);
*/

-- Specific for MHPB DDLs

CREATE table mhbp_auth
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(50)     NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    PARAMS          TEXT            not null
);

CREATE INDEX mhbp_auth_company_id_idx
    ON mhbp_auth (COMPANY_ID);

CREATE table mhbp_api
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    NAME            VARCHAR(250)    NOT NULL,
    CODE            VARCHAR(50)     NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    SCHEME          TEXT            not null
);

CREATE INDEX mhbp_api_company_id_idx
    ON mhbp_api (COMPANY_ID);

CREATE UNIQUE INDEX mhbp_api_code_idx
    ON mhbp_api (CODE);

CREATE table mhbp_kb
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(50)     NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    PARAMS          TEXT            not null,
    STATUS          tinyint         NOT NULL default 0
);

CREATE INDEX mhbp_kb_company_id_idx
    ON mhbp_kb (COMPANY_ID);

CREATE table mhbp_chapter
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    KB_ID           INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(100)    NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    PARAMS          LONGTEXT        not null,
    STATUS          tinyint         NOT NULL default 0,
    PROMPT_COUNT    int             not null
);

CREATE UNIQUE INDEX mhbp_chapter_kb_id_code_idx
    ON mhbp_chapter (KB_ID, CODE);

CREATE table mhbp_chat
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    NAME            VARCHAR(100)    NOT NULL,
    PARAMS          LONGTEXT        not null
);

CREATE INDEX mhbp_chat_company_id_idx
    ON mhbp_chat (COMPANY_ID);

CREATE table mhbp_chat_log
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    PARAMS          LONGTEXT        not null
);

CREATE table mhbp_part
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    CHAPTER_ID      INT UNSIGNED    NOT NULL,
    PARAMS          MEDIUMTEXT      not null
);

CREATE INDEX mhbp_part_chapter_id_idx
    ON mhbp_part (CHAPTER_ID);

CREATE table mhbp_answer
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    SESSION_ID      INT UNSIGNED  NOT NULL,
    CHAPTER_ID      INT UNSIGNED  NOT NULL,
    ANSWERED_ON     bigint          NOT NULL,
    Q_CODE          VARCHAR(50)     NOT NULL,
    STATUS          tinyint         NOT NULL,
    PARAMS          TEXT            not null,
    TOTAL           int             not null,
    FAILED          int             not null,
    SYSTEM_ERROR    int             not null
);

CREATE INDEX mhbp_answer_company_id_idx
    ON mhbp_answer (SESSION_ID);

CREATE table mhbp_session
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    EVALUATION_ID   INT UNSIGNED    NOT NULL,
    STARTED_ON      bigint          NOT NULL,
    PROVIDER_CODE   VARCHAR(50)     NOT NULL,
    FINISHED_ON     bigint,
    STATUS          tinyint         NOT NULL
);

CREATE INDEX mhbp_session_company_id_idx
    ON mhbp_session (COMPANY_ID);

CREATE table mhbp_evaluation
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    API_ID          INT UNSIGNED    NOT NULL,
    CHAPTER_IDS     VARCHAR(2048)   NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(50)     NOT NULL
);

CREATE INDEX mhbp_evaluation_company_id_idx
    ON mhbp_evaluation (COMPANY_ID);


CREATE table mhbp_scenario_group
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    NAME            VARCHAR(250)     NOT NULL,
    DESCRIPTION     VARCHAR(1000)    NOT NULL
);

CREATE INDEX mhbp_scenario_group_account_id_idx
    ON mhbp_scenario_group (ACCOUNT_ID);

CREATE table mhbp_scenario
(
    ID                  INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    ACCOUNT_ID          INT UNSIGNED    NOT NULL,
    SCENARIO_GROUP_ID   INT UNSIGNED    NOT NULL,
    CREATED_ON          bigint          NOT NULL,
    NAME                VARCHAR(50)     NOT NULL,
    DESCRIPTION         VARCHAR(250)    NOT NULL,
    PARAMS              TEXT            not null
);

CREATE INDEX mhbp_scenario_account_id_scenario_group_id_idx
    ON mhbp_scenario (ACCOUNT_ID, SCENARIO_GROUP_ID);


-- ---------------------------------------------------------------------
-- MH_COMM_CHANNEL - a single-use token that mints ONE account bound to
-- one SERVICE.
--
-- A communication channel is an authenticated account bound to one REST
-- endpoint. Nothing here names any business concept: SERVICE_TAG is an
-- opaque label supplied by whichever module declared the service, and
-- GRANTED_ROLE is the role that module asked for. This mechanism is
-- generic infrastructure; what the outside party does with the
-- credential it receives is out of scope.
--
-- The COUNTERPARTY is whoever activates the token. INTENDED_FOR records
-- who the issuer MEANT to send it to, written at ISSUE time so a human
-- can later notice a mismatch. Nothing detects it automatically, and
-- recording it at activation would record whoever showed up - a
-- different fact.
--
-- Single-use is enforced by a COLUMN, not by cryptography:
-- ACTIVATED_ON IS NOT NULL means used, permanently. A nullable timestamp
-- makes "used" and "no longer valid" the same fact, written once.
--
-- EXPIRED_ON is an absolute epoch-millis deadline held in the row rather
-- than embedded in the token, so expiry needs no sweep job and no token
-- parsing to evaluate.
--
-- ISSUING and REVOKING are runtime operations on this table. Only the
-- SERVICE REGISTRY is configuration - services change when a deployment
-- changes, channels change while it runs, and a channel that needed a
-- redeploy to close would not be a control anyone could use.
-- ---------------------------------------------------------------------
create table mh_comm_channel
(
    ID                    INT UNSIGNED   NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION               INT UNSIGNED NOT NULL,
    -- mh_company.UNIQUE_ID of the company issuing the channel.
    COMPANY_ID            INT UNSIGNED NOT NULL,
    -- Opaque service label from the registry; decides GRANTED_ROLE.
    SERVICE_TAG           varchar(50)    NOT NULL,
    -- The ROLE_* an activated account receives. Copied from the registry at
    -- ISSUE time so the grant is fixed when the operator decided it, not
    -- re-resolved later against a registry that may have changed.
    GRANTED_ROLE          varchar(100)   NOT NULL,
    -- High-entropy random, generated with SecureRandom. Unique installation-wide.
    TOKEN                 varchar(50)    NOT NULL,
    -- Free-text: who the issuer meant to give this to. Audit only, gates nothing.
    INTENDED_FOR          varchar(250),
    DESCRIPTION           varchar(250),
    CREATED_ON            bigint         NOT NULL,
    -- Absolute epoch-millis deadline. Past this, activation is refused.
    EXPIRED_ON            bigint         NOT NULL,
    CREATED_BY_ACCOUNT_ID INT UNSIGNED   NOT NULL,
    -- NOT NULL => already activated. This column IS the single-use guarantee.
    ACTIVATED_ON          bigint,
    -- The account minted on activation. NULL until then.
    ACCOUNT_ID            INT UNSIGNED  ,
    -- Withdrawn by an operator before activation, or revoked after it.
    IS_DELETED            BOOLEAN        NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX mh_comm_channel_token_unq_idx
    ON mh_comm_channel (TOKEN);

CREATE INDEX mh_comm_channel_company_id_idx
    ON mh_comm_channel (COMPANY_ID);

CREATE INDEX mh_comm_channel_account_id_idx
    ON mh_comm_channel (ACCOUNT_ID);


-- LICENSE-038, local (offline signed-file) license manager.
--
-- mh_license_artifact holds ONE ROW PER INSTALLED LICENSE and every non-deleted row is live: an
-- installation holds a SET of licenses, not one. A trial cannot be extended (iat is fixed at
-- signing), so continuing one means installing a second license beside the first, and the
-- effective entitlement is the union of every currently-valid row.
--
-- TOKEN_HASH carries a unique index so re-installing a license you already have is a no-op rather
-- than a second row; without it the set fills with copies of one grant and the admin page becomes
-- unreadable. Removal flips IS_DELETED rather than deleting, so the audit trail survives.
--
-- CREATED_ON records when a license was installed on THIS dispatcher and is audit/display only.
-- It MUST NOT become an input to validity: expiry runs from the signed iat, and expiring relative
-- to a locally-recorded first-seen instant would reset every time the row was deleted.
--
-- mh_license_installation holds EXACTLY ONE ROW, written once at first boot: the installation
-- UUID that an installationId-bound license is checked against.

CREATE TABLE mh_license_artifact
(
    ID          INT UNSIGNED  NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION     INT UNSIGNED  NOT NULL,
    CREATED_ON  bigint        NOT NULL,
    TOKEN_HASH  VARCHAR(100)  NOT NULL,
    IS_DELETED  BOOLEAN       NOT NULL DEFAULT FALSE,
    PARAMS      MEDIUMTEXT    NOT NULL
);

CREATE UNIQUE INDEX mh_license_artifact_token_hash_unq_idx
    ON mh_license_artifact (TOKEN_HASH);

CREATE TABLE mh_license_installation
(
    ID          INT UNSIGNED  NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION     INT UNSIGNED  NOT NULL,
    CREATED_ON  bigint        NOT NULL,
    PARAMS      MEDIUMTEXT    NOT NULL
);

CREATE TABLE mh_execution_gate
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    SCOPE           VARCHAR(20)     NOT NULL,
    REF_KEY         VARCHAR(500)    NOT NULL,
    BLOCKED_UNTIL   BIGINT UNSIGNED NOT NULL,
    CREATED_ON      BIGINT UNSIGNED NOT NULL,
    REASON_CODE     VARCHAR(50)     NOT NULL,
    PARAMS          MEDIUMTEXT      NOT NULL
);

CREATE UNIQUE INDEX mh_execution_gate_scope_ref_key_unq_idx
    ON mh_execution_gate (SCOPE, REF_KEY);

-- A schedule: which SourceCode MH launches by itself, with which input values and at which times.
-- NEXT_FIRE_ON is the next occurrence in epoch millis, null when there is none.

CREATE TABLE mh_schedule
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,   -- mh_company.UNIQUE_ID
    ACCOUNT_ID      INT UNSIGNED    NOT NULL,
    NAME            VARCHAR(100)    NOT NULL,
    STATE           VARCHAR(20)     NOT NULL,
    NEXT_FIRE_ON    BIGINT UNSIGNED,
    CREATED_ON      BIGINT UNSIGNED NOT NULL,
    UPDATED_ON      BIGINT UNSIGNED NOT NULL,
    PARAMS          MEDIUMTEXT      NOT NULL
);

CREATE UNIQUE INDEX mh_schedule_company_id_name_unq_idx
    ON mh_schedule (COMPANY_ID, NAME);

CREATE INDEX mh_schedule_state_next_fire_on_idx
    ON mh_schedule (STATE, NEXT_FIRE_ON);

-- One record per occurrence of a schedule that came due, and per run started by hand.
-- (SCHEDULE_ID, KIND, SCHEDULED_ON) refuses a second record of one occurrence whatever the code does.

CREATE TABLE mh_schedule_run
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    SCHEDULE_ID     INT UNSIGNED    NOT NULL,
    KIND            VARCHAR(10)     NOT NULL,
    SCHEDULED_ON    BIGINT UNSIGNED NOT NULL,
    STATE           VARCHAR(30)     NOT NULL,
    NEXT_ATTEMPT_ON BIGINT UNSIGNED,
    EXEC_CONTEXT_ID INT UNSIGNED,
    CREATED_ON      BIGINT UNSIGNED NOT NULL,
    FINISHED_ON     BIGINT UNSIGNED,
    PARAMS          MEDIUMTEXT      NOT NULL
);

CREATE UNIQUE INDEX mh_schedule_run_schedule_kind_on_unq_idx
    ON mh_schedule_run (SCHEDULE_ID, KIND, SCHEDULED_ON);

CREATE INDEX mh_schedule_run_state_idx
    ON mh_schedule_run (STATE);

-- Runtime-typed record store. TYPE is a column VALUE, never an enum: a new kind of thing is a new
-- string and needs no DDL, no recompile and no restart.
-- BODY is the system of record and is OPAQUE to MH - it is never parsed here. TYPE and REC_KEY are
-- caller-supplied identity, projected into indexed columns.
-- (COMPANY_ID, TYPE, REC_KEY) is the natural key: a replayed batch upserts onto the same rows
-- instead of appending duplicates, which is what makes an effectful task safe to retry.
-- The id comes from mh_gen_ids via @TableGenerator - no IDENTITY / AUTO_INCREMENT / SERIAL, so the
-- same DDL behaves identically on every dialect.

CREATE TABLE MH_META_STORAGE
(
    ID          bigint NOT NULL PRIMARY KEY,
    VERSION     INT NOT NULL,
    COMPANY_ID  bigint NOT NULL,
    TYPE        VARCHAR(50) NOT NULL,
    REC_KEY     VARCHAR(191) NOT NULL,
    BODY        MEDIUMTEXT NOT NULL,
    GEN         bigint NOT NULL,
    UPDATED_AT  bigint NOT NULL,
    CONSTRAINT UK_MH_META_STORAGE UNIQUE (COMPANY_ID, TYPE, REC_KEY)
);

CREATE INDEX mh_meta_storage_company_type_gen_idx ON MH_META_STORAGE(COMPANY_ID, TYPE, GEN);

CREATE TABLE MH_META_STORAGE_REGISTRY
(
    ID          bigint NOT NULL AUTO_INCREMENT PRIMARY KEY,
    VERSION     INT NOT NULL,
    COMPANY_ID  bigint NOT NULL,
    CREATED_ON  bigint NOT NULL,
    PARAMS      MEDIUMTEXT NOT NULL,
    META_TABLE  VARCHAR(50),
    PROD        boolean DEFAULT false
);

CREATE UNIQUE INDEX mh_meta_storage_registry_company_table_prod_idx ON MH_META_STORAGE_REGISTRY (COMPANY_ID, META_TABLE, PROD);

insert into mh_gen_ids
(SEQUENCE_NAME, SEQUENCE_NEXT_VALUE)
values ('mh_meta_storage_ids', 0);

CREATE TABLE MH_META_STORAGE_SYNTHETIC
(
    ID          bigint NOT NULL PRIMARY KEY,
    VERSION     INT NOT NULL,
    COMPANY_ID  bigint NOT NULL,
    TYPE        VARCHAR(50) NOT NULL,
    REC_KEY     VARCHAR(191) NOT NULL,
    BODY        MEDIUMTEXT NOT NULL,
    GEN         bigint NOT NULL,
    UPDATED_AT  bigint NOT NULL,
    CONSTRAINT UK_MH_META_STORAGE_SYNTHETIC UNIQUE (COMPANY_ID, TYPE, REC_KEY)
);

CREATE INDEX mh_meta_storage_synthetic_company_type_gen_idx ON MH_META_STORAGE_SYNTHETIC(COMPANY_ID, TYPE, GEN);

insert into mh_gen_ids
(SEQUENCE_NAME, SEQUENCE_NEXT_VALUE)
values ('mh_meta_storage_synthetic_ids', 0);

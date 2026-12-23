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


-- !!!!! DO NOT CHANGE THE TYPE OF ID FIELD. IT MUST BE NUMERIC(10, 0) !!!!!!!
create table MH_IDS
(
    ID      NUMERIC(10, 0) PRIMARY KEY,
    STUB    varchar(1) null
);

CREATE TABLE mh_function_execution_time
(
    ID                  SERIAL PRIMARY KEY,
    VERSION             NUMERIC(10, 0)  NOT NULL,
    CREATED_ON          bigint not null,
    FUNCTION_TYPE       VARCHAR(50) NOT NULL,
    KEY_SHA256_LENGTH   VARCHAR(100) NOT NULL,
    KEY_VALUE           VARCHAR(512) NOT NULL,
    PARAMS              TEXT null
);

CREATE UNIQUE INDEX mh_function_execution_time_key_sha256_length_unq_idx
    ON mh_function_execution_time (KEY_SHA256_LENGTH);

CREATE INDEX mh_function_execution_time_function_type_idx
    ON mh_function_execution_time (FUNCTION_TYPE);

CREATE TABLE MH_CACHE_PROCESS
(
    ID                  SERIAL PRIMARY KEY,
    VERSION             NUMERIC(10, 0)  NOT NULL,
    CREATED_ON          bigint not null,
    FUNCTION_CODE       VARCHAR(100) NOT NULL,
    KEY_SHA256_LENGTH   VARCHAR(100) NOT NULL,
    KEY_VALUE           VARCHAR(512) NOT NULL
);

CREATE UNIQUE INDEX MH_CACHE_PROCESS_KEY_SHA256_LENGTH_UNQ_IDX
    ON MH_CACHE_PROCESS (KEY_SHA256_LENGTH);

CREATE INDEX MH_CACHE_PROCESS_FUNCTION_CODE_IDX
    ON MH_CACHE_PROCESS (FUNCTION_CODE);

CREATE TABLE mh_cache_variable
(
    ID                  SERIAL PRIMARY KEY,
    VERSION             NUMERIC(5, 0)  NOT NULL,
    CACHE_PROCESS_ID    NUMERIC(10, 0) NOT NULL,
    VARIABLE_NAME       VARCHAR(250) NOT NULL,
    CREATED_ON          bigint not null,
    VARIABLE_BLOB_ID    NUMERIC(10),
    IS_NULLIFIED        BOOLEAN not null default false
);

CREATE INDEX MH_CACHE_VARIABLE_CACHE_FUNCTION_ID_IDX
    ON MH_CACHE_VARIABLE (CACHE_PROCESS_ID);

create table MH_GEN_IDS
(
    SEQUENCE_NAME       varchar(50) not null,
    SEQUENCE_NEXT_VALUE NUMERIC(10, 0)  NOT NULL
);

CREATE UNIQUE INDEX MH_GEN_IDS_SEQUENCE_NAME_UNQ_IDX
    ON MH_GEN_IDS (SEQUENCE_NAME);

CREATE TABLE MH_DISPATCHER
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    CODE            VARCHAR(50)   NOT NULL,
    PARAMS          TEXT not null
);

CREATE UNIQUE INDEX MH_DISPATCHER_CODE_UNQ_IDX
    ON MH_DISPATCHER (CODE);

CREATE TABLE MH_COMPANY
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0) NOT NULL,
    UNIQUE_ID         NUMERIC(10, 0) NOT NULL,
    IS_DELETED        BOOLEAN        NOT NULL DEFAULT FALSE,
    HEAD_REVISION_ID  NUMERIC(10, 0)
);

CREATE UNIQUE INDEX MH_COMPANY_UNIQUE_ID_UNQ_IDX
    ON MH_COMPANY (UNIQUE_ID);

CREATE INDEX MH_COMPANY_HEAD_REVISION_ID_IDX
    ON MH_COMPANY (HEAD_REVISION_ID);

CREATE TABLE MH_COMPANY_REVISION
(
    ID          SERIAL PRIMARY KEY,
    VERSION     NUMERIC(10, 0) NOT NULL,
    COMPANY_ID  NUMERIC(10, 0) NOT NULL,
    REVISION    NUMERIC(10, 0) NOT NULL,
    NAME        VARCHAR(50)    NOT NULL,
    PARAMS      TEXT,
    IS_DELETED  BOOLEAN        NOT NULL DEFAULT FALSE,
    CREATED_ON  bigint         NOT NULL
);

CREATE UNIQUE INDEX MH_COMPANY_REVISION_COMPANY_ID_REVISION_UNQ_IDX
    ON MH_COMPANY_REVISION (COMPANY_ID, REVISION);

CREATE INDEX MH_COMPANY_REVISION_COMPANY_ID_IDX
    ON MH_COMPANY_REVISION (COMPANY_ID);

-- Seed: 'Management company' — envelope + first revision
insert into MH_COMPANY
(id, version, UNIQUE_ID, IS_DELETED, HEAD_REVISION_ID)
VALUES
(nextval('mh_company_id_seq'), 0, 1, false, null);

insert into MH_COMPANY_REVISION
(id, version, COMPANY_ID, REVISION, NAME, PARAMS, IS_DELETED, CREATED_ON)
VALUES
(nextval('mh_company_revision_id_seq'), 0,
 (select ID from MH_COMPANY where UNIQUE_ID=1), 1, 'Management company', '', false,
 EXTRACT(EPOCH FROM CURRENT_TIMESTAMP)::bigint * 1000);

update MH_COMPANY set HEAD_REVISION_ID =
    (select ID from MH_COMPANY_REVISION where COMPANY_ID=(select ID from MH_COMPANY where UNIQUE_ID=1) and REVISION=1)
    where UNIQUE_ID=1;

-- Seed: 'Company #1' (UNIQUE_ID=2) - envelope + first revision
insert into MH_COMPANY
(id, version, UNIQUE_ID, IS_DELETED, HEAD_REVISION_ID)
VALUES
(nextval('mh_company_id_seq'), 0, 2, false, null);

insert into MH_COMPANY_REVISION
(id, version, COMPANY_ID, REVISION, NAME, PARAMS, IS_DELETED, CREATED_ON)
VALUES
(nextval('mh_company_revision_id_seq'), 0,
 (select ID from MH_COMPANY where UNIQUE_ID=2), 1, 'Company #1', '', false,
 EXTRACT(EPOCH FROM CURRENT_TIMESTAMP)::bigint * 1000);

update MH_COMPANY set HEAD_REVISION_ID =
    (select ID from MH_COMPANY_REVISION where COMPANY_ID=(select ID from MH_COMPANY where UNIQUE_ID=2) and REVISION=1)
    where UNIQUE_ID=2;

-- !!! this insert must be after creating the management company
insert into MH_GEN_IDS
(SEQUENCE_NAME, SEQUENCE_NEXT_VALUE)
select 'mh_ids', max(UNIQUE_ID) from mh_company;

create table MH_ACCOUNT
(
  ID                  SERIAL PRIMARY KEY,
  VERSION             NUMERIC(10, 0) NOT NULL,
  COMPANY_ID          NUMERIC(10, 0) NOT NULL,
  USERNAME            varchar(50)    not null,
  PASSWORD            varchar(100),          -- plan 079: NULL for an external account (no local password)
  ROLES               varchar(100),
  is_acc_not_expired  BOOLEAN        not null default true,
  is_not_locked       BOOLEAN        not null default false,
  is_cred_not_expired BOOLEAN        not null default false,
  is_enabled          BOOLEAN        not null default false,
  CREATED_ON          bigint         not null,
  IS_DELETED          BOOLEAN        NOT NULL DEFAULT FALSE,
  HEAD_REVISION_ID    NUMERIC(10, 0),
    -- Which mechanism owns this account's ROLE SET; NULL = ordinary human
    -- administration. Values are the names of RoleManager constants.
    -- Locks ROLES only -- never IS_ENABLED, because disabling an account is
    -- the revocation lever and locking that would leave an operator with no
    -- way to shut a mechanism-owned account down without a redeploy.
    MANAGED_BY          varchar(50),
  EXT_SUBJECT         varchar(512),          -- plan 079: NameID (sso) or role ARN (iam) of an external account
  EXT_PROVIDER_ID     NUMERIC(10, 0)         -- plan 079: MH_SSO_PROVIDER.ID of the last SSO sign-in
);

CREATE INDEX mh_account_company_id_idx
    ON mh_account (COMPANY_ID);

CREATE UNIQUE INDEX MH_ACCOUNT_USERNAME_UNQ_IDX
    ON MH_ACCOUNT (USERNAME);

CREATE INDEX MH_ACCOUNT_HEAD_REVISION_ID_IDX
    ON MH_ACCOUNT (HEAD_REVISION_ID);

-- plan 079: one external account per (subject, company); NULL subjects (local accounts) never collide
CREATE UNIQUE INDEX MH_ACCOUNT_EXT_SUBJECT_COMPANY_UNQ_IDX ON MH_ACCOUNT (EXT_SUBJECT, COMPANY_ID);

CREATE TABLE MH_ACCOUNT_REVISION
(
    ID            SERIAL PRIMARY KEY,
    VERSION       NUMERIC(10, 0) NOT NULL,
    ACCOUNT_ID    NUMERIC(10, 0) NOT NULL,
    REVISION      NUMERIC(10, 0) NOT NULL,
    PUBLIC_NAME   varchar(100)   NOT NULL,
    MAIL_ADDRESS  varchar(100),
    PHONE         varchar(100),
    PHONE_AS_STR  varchar(100),
    UPDATED_ON    bigint         NOT NULL,
    SECRET_KEY    varchar(25),
    TWO_FA        BOOLEAN        NOT NULL DEFAULT FALSE,
    PARAMS        TEXT,
    IS_DELETED    BOOLEAN        NOT NULL DEFAULT FALSE,
    CREATED_ON    bigint         NOT NULL
);

CREATE UNIQUE INDEX MH_ACCOUNT_REVISION_ACCOUNT_ID_REVISION_UNQ_IDX
    ON MH_ACCOUNT_REVISION (ACCOUNT_ID, REVISION);

CREATE INDEX MH_ACCOUNT_REVISION_ACCOUNT_ID_IDX
    ON MH_ACCOUNT_REVISION (ACCOUNT_ID);

-- plan 079: the SSO identity providers - global, managed by the management company; disabled, never removed
create table MH_SSO_PROVIDER
(
  ID                  SERIAL PRIMARY KEY,
  VERSION             NUMERIC(10, 0) NOT NULL,
  ENTITY_ID           varchar(512)   not null,
  DISPLAY_NAME        varchar(250)   not null,
  METADATA_XML        TEXT           not null,
  ALLOWED_DOMAINS     varchar(1024)  not null,   -- comma-separated, at least one
  IS_ENABLED          BOOLEAN        not null default true,
  CREATED_ON          bigint         not null,
  UPDATED_ON          bigint         not null
);
CREATE UNIQUE INDEX MH_SSO_PROVIDER_ENTITY_ID_UNQ_IDX ON MH_SSO_PROVIDER (ENTITY_ID);

-- plan 079: (provider, group value as the provider sends it) -> (MH company UNIQUE_ID, roles)
create table MH_SSO_GROUP_MAPPING
(
  ID                  SERIAL PRIMARY KEY,
  VERSION             NUMERIC(10, 0) NOT NULL,
  PROVIDER_ID         NUMERIC(10, 0) NOT NULL,   -- MH_SSO_PROVIDER.ID
  GROUP_VALUE         varchar(250)   not null,   -- as the provider sends it
  COMPANY_ID          NUMERIC(10, 0) NOT NULL,   -- MH_COMPANY.UNIQUE_ID
  ROLES               varchar(250)   not null,
  CREATED_ON          bigint         not null
);
CREATE UNIQUE INDEX MH_SSO_GROUP_MAPPING_UNQ_IDX ON MH_SSO_GROUP_MAPPING (PROVIDER_ID, GROUP_VALUE, COMPANY_ID);

-- plan 079: an IAM role, as STS's GetCallerIdentity names it once normalized -> (MH company UNIQUE_ID, roles)
create table MH_IAM_ROLE_MAPPING
(
  ID                  SERIAL PRIMARY KEY,
  VERSION             NUMERIC(10, 0) NOT NULL,
  ROLE_ARN            varchar(512)   not null,   -- arn:aws:iam::<account>:role/<name>
  COMPANY_ID          NUMERIC(10, 0) NOT NULL,   -- MH_COMPANY.UNIQUE_ID
  ROLES               varchar(250)   not null,
  CREATED_ON          bigint         not null
);
CREATE UNIQUE INDEX MH_IAM_ROLE_MAPPING_UNQ_IDX ON MH_IAM_ROLE_MAPPING (ROLE_ARN, COMPANY_ID);

CREATE TABLE MH_PROCESSOR
(
  ID          SERIAL PRIMARY KEY,
  VERSION     NUMERIC(10, 0)  NOT NULL,
  UPDATED_ON  bigint not null,
  IP          VARCHAR(30),
  DESCRIPTION VARCHAR(250),
  STATUS      TEXT NOT NULL
);

CREATE TABLE MH_PROCESSOR_CORE
(
  ID                SERIAL PRIMARY KEY,
  VERSION           NUMERIC(10, 0)  NOT NULL,
  PROCESSOR_ID      NUMERIC(10, 0) NOT NULL,
  UPDATED_ON        bigint not null,
  CORE_CODE         VARCHAR(20),
  DESCRIPTION       VARCHAR(250),
  STATUS            TEXT NOT NULL
);

CREATE INDEX MH_PROCESSOR_CORE_PROCESSOR_ID_IDX
    ON MH_PROCESSOR_CORE (PROCESSOR_ID);

CREATE TABLE MH_LOG_DATA
(
  ID          SERIAL PRIMARY KEY,
  REF_ID      NUMERIC(10, 0) NOT NULL,
  VERSION     NUMERIC(5, 0)  NOT NULL,
  UPDATE_TS   TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
  LOG_TYPE    NUMERIC(5, 0)  NOT NULL,
  LOG_DATA    TEXT not null
);

CREATE TABLE MH_VARIABLE
(
  ID                SERIAL PRIMARY KEY,
  VERSION           NUMERIC(5, 0) NOT NULL,
  IS_INITED         BOOLEAN not null default false,
  IS_NULLIFIED      BOOLEAN not null default false,
  NAME              VARCHAR(250) not null,
  TASK_CONTEXT_ID   VARCHAR(250) not null,
  EXEC_CONTEXT_ID   NUMERIC(10, 0) not null,
  VARIABLE_BLOB_ID  NUMERIC(10, 0),
  UPLOAD_TS         TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
  FILENAME          VARCHAR(150),
  PARAMS            VARCHAR(250) not null
);

CREATE INDEX MH_VARIABLE_EXEC_CONTEXT_ID_IDX
    ON MH_VARIABLE (EXEC_CONTEXT_ID);

CREATE INDEX MH_VARIABLE_NAME_IDX
  ON MH_VARIABLE (NAME);

CREATE UNIQUE INDEX mh_variable_name_all_context_ids_unq_idx
    ON MH_VARIABLE (NAME, TASK_CONTEXT_ID, EXEC_CONTEXT_ID);

CREATE INDEX mh_variable_variable_blob_id_unq_idx
    ON mh_variable (VARIABLE_BLOB_ID);

CREATE TABLE mh_variable_blob
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(5, 0) NOT NULL,
    DATA              OID,
    IS_MATERIALIZED   BOOLEAN    not null default false,
    KIND              VARCHAR(20) not null default 'MH'
);

--  its name is VARIABLE_GLOBAL, not GLOBAL_VARIABLE because I want these tables to be in the same spot in scheme
CREATE TABLE MH_VARIABLE_GLOBAL
(
    ID            SERIAL PRIMARY KEY,
    VERSION       NUMERIC(5, 0) NOT NULL,
    NAME          VARCHAR(250) not null,
    UPLOAD_TS     TIMESTAMP DEFAULT CURRENT_TIMESTAMP    NOT NULL,
    VARIABLE_BLOB_ID NUMERIC(10),
    FILENAME      VARCHAR(150),
    PARAMS        TEXT not null
);

CREATE UNIQUE INDEX MH_VARIABLE_GLOBAL_NAME_UNQ_IDX
    ON MH_VARIABLE_GLOBAL (NAME);

CREATE TABLE MH_EXPERIMENT
(
  ID                SERIAL PRIMARY KEY,
  VERSION           NUMERIC(5, 0)  NOT NULL,
  EXEC_CONTEXT_ID   NUMERIC(10, 0),
  CODE              VARCHAR(255)   NOT NULL,
  PARAMS            TEXT not null
);

CREATE UNIQUE INDEX mh_experiment_exec_context_id_unq_idx
    ON mh_experiment (EXEC_CONTEXT_ID);

CREATE UNIQUE INDEX MH_EXPERIMENT_CODE_UNQ_IDX
  ON MH_EXPERIMENT (CODE);

CREATE TABLE MH_SERIES
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(5, 0)  NOT NULL,
    NAME            VARCHAR(255)    NOT NULL,
    PARAMS          TEXT      not null
);

CREATE UNIQUE INDEX MH_SERIES_NAME_UNQ_IDX
    ON MH_SERIES (NAME);

CREATE TABLE MH_TASK
(
  ID                            SERIAL PRIMARY KEY,
  VERSION                       NUMERIC(10, 0)  NOT NULL,
  PARAMS                        TEXT not null,
  CORE_ID                       NUMERIC(10, 0),
  ASSIGNED_ON                   bigint,
  UPDATED_ON                    bigint,
  COMPLETED_ON                  bigint,
  IS_COMPLETED                  smallint not null default 0,
  FUNCTION_EXEC_RESULTS         TEXT,
  EXEC_CONTEXT_ID               NUMERIC(10, 0)   NOT NULL,
  EXEC_STATE                    smallint not null default 0,
  IS_RESULT_RECEIVED            smallint not null default 0,
  RESULT_RESOURCE_SCHEDULED_ON  bigint,
  ACCESS_BY_PROCESSOR_ON        bigint
);

CREATE INDEX MH_TASK_CORE_ID_IDX
    ON MH_TASK (CORE_ID);

-- TaskRepository.findExecStateByCoreId (core_id + exec_state) - without it the core's whole Task history is read
CREATE INDEX MH_TASK_CORE_ID_EXEC_STATE_IDX
    ON MH_TASK (CORE_ID, EXEC_STATE);

CREATE INDEX MH_TASK_EXEC_CONTEXT_ID_IDX
    ON MH_TASK (EXEC_CONTEXT_ID);

CREATE TABLE MH_FUNCTION
(
  ID                SERIAL PRIMARY KEY,
  VERSION           NUMERIC(5, 0)  NOT NULL,
  FUNCTION_CODE     VARCHAR(100)  not null,
  FUNCTION_TYPE     VARCHAR(50) not null,
  PARAMS            TEXT not null,
  VARIABLE_BLOB_ID  NUMERIC(10, 0)
);

CREATE UNIQUE INDEX MH_FUNCTION_FUNCTION_CODE_UNQ_IDX
  ON MH_FUNCTION (FUNCTION_CODE);

CREATE INDEX MH_FUNCTION_FUNCTION_TYPE_IDX
  ON MH_FUNCTION (FUNCTION_TYPE);

CREATE TABLE MH_SOURCE_CODE
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(5, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0) NOT NULL,
    UID             varchar(250)  NOT NULL,
    CREATED_ON      bigint NOT NULL,
    PARAMS          TEXT not null,
    IS_VALID        BOOLEAN not null default false,
    LATCH           varchar(50),
    SC_TYPE         varchar(50)
);

CREATE INDEX MH_SOURCE_CODE_COMPANY_ID_IDX
    ON MH_SOURCE_CODE (COMPANY_ID);

CREATE UNIQUE INDEX MH_SOURCE_CODE_UID_UNQ_IDX
    ON MH_SOURCE_CODE (UID);

CREATE TABLE MH_EXEC_CONTEXT
(
  ID                    SERIAL PRIMARY KEY,
  VERSION               NUMERIC(5, 0)  NOT NULL,
  SOURCE_CODE_ID        NUMERIC(10, 0) NOT NULL,
  COMPANY_ID            NUMERIC(10, 0) NOT NULL,
  ACCOUNT_ID            NUMERIC(10, 0) NOT NULL,
  CREATED_ON            bigint NOT NULL,
  COMPLETED_ON          bigint,
  PARAMS                TEXT NOT NULL,
  IS_VALID              BOOLEAN default false not null,
  STATE                 smallint not null default 0,
  ROOT_EXEC_CONTEXT_ID   NUMERIC(10, 0),
  LATCH                  varchar(50)
);

CREATE INDEX MH_EXEC_CONTEXT_STATE_IDX
    ON MH_EXEC_CONTEXT (STATE);

CREATE INDEX MH_EXEC_CONTEXT_ID_SOURCE_CODE_ID_IDX
    ON MH_EXEC_CONTEXT (ID, SOURCE_CODE_ID);

CREATE INDEX MH_EXEC_CONTEXT_ROOT_EXEC_CONTEXT_ID_IDX
    ON MH_EXEC_CONTEXT (ROOT_EXEC_CONTEXT_ID);

-- 041 ExecContext segments: one record per grafted line (with its nested subtree) plus the root segment
-- 076: the record keeps only the tries of its Tasks (PARAMS); the lines and STRUCTURE_HASH are in
-- MH_EXEC_CONTEXT_SEGMENT_GRAPH, the states in MH_EXEC_CONTEXT_SEGMENT_TASK_STATE, the variable states in
-- MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE
CREATE TABLE MH_EXEC_CONTEXT_SEGMENT
(
    ID                bigint NOT NULL PRIMARY KEY,
    VERSION           NUMERIC(5, 0)  NOT NULL,
    EXEC_CONTEXT_ID   NUMERIC(10, 0) NOT NULL,
    LINE_CTX_ID       VARCHAR(250)   NOT NULL,
    FORK_TASK_ID      NUMERIC(10, 0) default NULL,
    CREATED_ON        bigint not null,
    PARAMS            TEXT NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_ec_line_ctx_unq_idx
    ON MH_EXEC_CONTEXT_SEGMENT (EXEC_CONTEXT_ID, LINE_CTX_ID);

CREATE INDEX mh_exec_context_segment_ec_fork_idx
    ON MH_EXEC_CONTEXT_SEGMENT (EXEC_CONTEXT_ID, FORK_TASK_ID);

-- ID is assigned: the writer allocates it from mh_ids (ExecContextSegmentIdService) before building the row, so
-- LINE_CTX_ID (seed + id, decision 10) is in the one INSERT.

-- 076 ExecContext segment parts: the graph (lines) of one segment; one record per segment
CREATE TABLE MH_EXEC_CONTEXT_SEGMENT_GRAPH
(
    ID                        SERIAL PRIMARY KEY,
    VERSION                   NUMERIC(5, 0)  NOT NULL,
    EXEC_CONTEXT_SEGMENT_ID   bigint         NOT NULL,
    EXEC_CONTEXT_ID           NUMERIC(10, 0) NOT NULL,
    STRUCTURE_HASH            VARCHAR(64)    NOT NULL,
    PARAMS                    TEXT           NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_graph_seg_unq_idx
    ON MH_EXEC_CONTEXT_SEGMENT_GRAPH (EXEC_CONTEXT_SEGMENT_ID);

CREATE INDEX mh_exec_context_segment_graph_ec_idx
    ON MH_EXEC_CONTEXT_SEGMENT_GRAPH (EXEC_CONTEXT_ID);

-- 076 ExecContext segment parts: the exec states of one segment's Tasks; one record per segment
CREATE TABLE MH_EXEC_CONTEXT_SEGMENT_TASK_STATE
(
    ID                        SERIAL PRIMARY KEY,
    VERSION                   NUMERIC(5, 0)  NOT NULL,
    EXEC_CONTEXT_SEGMENT_ID   bigint         NOT NULL,
    EXEC_CONTEXT_ID           NUMERIC(10, 0) NOT NULL,
    PARAMS                    TEXT           NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_task_state_seg_unq_idx
    ON MH_EXEC_CONTEXT_SEGMENT_TASK_STATE (EXEC_CONTEXT_SEGMENT_ID);

CREATE INDEX mh_exec_context_segment_task_state_ec_idx
    ON MH_EXEC_CONTEXT_SEGMENT_TASK_STATE (EXEC_CONTEXT_ID);

-- 076 ExecContext segment parts: the variable-state entries of one segment's Tasks; one record per segment
CREATE TABLE MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE
(
    ID                        SERIAL PRIMARY KEY,
    VERSION                   NUMERIC(5, 0)  NOT NULL,
    EXEC_CONTEXT_SEGMENT_ID   bigint         NOT NULL,
    EXEC_CONTEXT_ID           NUMERIC(10, 0) NOT NULL,
    PARAMS                    TEXT           NOT NULL
);

CREATE UNIQUE INDEX mh_exec_context_segment_variable_state_seg_unq_idx
    ON MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE (EXEC_CONTEXT_SEGMENT_ID);

CREATE INDEX mh_exec_context_segment_variable_state_ec_idx
    ON MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE (EXEC_CONTEXT_ID);

-- 041 ExecContext segments: one record per join vertex
CREATE TABLE MH_EXEC_CONTEXT_JOIN
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(5, 0)  NOT NULL,
    EXEC_CONTEXT_ID   NUMERIC(10, 0) NOT NULL,
    JOIN_TASK_ID      NUMERIC(10, 0) NOT NULL,
    LINES_REGISTERED  INT            NOT NULL DEFAULT 0,
    LINES_FINISHED    INT            NOT NULL DEFAULT 0,
    LINES_DEAD        INT            NOT NULL DEFAULT 0,
    IS_CLOSED         BOOLEAN        NOT NULL DEFAULT FALSE,
    CREATED_ON        bigint not null
);

CREATE UNIQUE INDEX mh_exec_context_join_ec_join_task_unq_idx
    ON MH_EXEC_CONTEXT_JOIN (EXEC_CONTEXT_ID, JOIN_TASK_ID);

CREATE TABLE MH_EXPERIMENT_RESULT
(
  ID            SERIAL PRIMARY KEY,
  VERSION       NUMERIC(5, 0)  NOT NULL,
  COMPANY_ID    NUMERIC(10, 0) NOT NULL,
  NAME          VARCHAR(50)   NOT NULL,
  DESCRIPTION   VARCHAR(250)  NOT NULL,
  CODE          VARCHAR(50)   NOT NULL,
  CREATED_ON    bigint not null,
  EXPERIMENT    TEXT NOT NULL
);

CREATE TABLE MH_EXPERIMENT_TASK
(
    ID                  SERIAL PRIMARY KEY,
    VERSION             NUMERIC(5, 0)  NOT NULL,
    EXPERIMENT_RESULT_ID    NUMERIC(10, 0)   NOT NULL,
    TASK_ID             NUMERIC(10, 0)   NOT NULL,
    PARAMS              TEXT not null
);

CREATE INDEX MH_EXPERIMENT_TASK_EXPERIMENT_RESULT_ID_IDX
    ON MH_EXPERIMENT_TASK (EXPERIMENT_RESULT_ID);

CREATE UNIQUE INDEX MH_EXPERIMENT_TASK_EXPERIMENT_RESULT_ID_TASK_ID_UNQ_IDX
    ON MH_EXPERIMENT_TASK (EXPERIMENT_RESULT_ID, TASK_ID);

create table MH_BATCH
(
  ID                SERIAL PRIMARY KEY,
  VERSION           NUMERIC(10, 0)  NOT NULL,
  COMPANY_ID        NUMERIC(10, 0) NOT NULL,
  ACCOUNT_ID        NUMERIC(10, 0) NOT NULL,
  SOURCE_CODE_ID           NUMERIC(10, 0) NOT NULL,
  EXEC_CONTEXT_ID       NUMERIC(10, 0),
  DATA_ID           NUMERIC(10, 0),
  CREATED_ON        bigint         NOT NULL,
  EXEC_STATE        smallint not null default 0,
  PARAMS            TEXT,
  IS_DELETED        BOOLEAN not null default false
);

CREATE INDEX MH_BATCH_EXEC_CONTEXT_ID_IDX
    ON MH_BATCH (EXEC_CONTEXT_ID);

CREATE INDEX MH_BATCH_EXEC_STATE_IDX
    ON MH_BATCH (EXEC_STATE);

CREATE INDEX MH_BATCH_COMPANY_ID_IDX
    ON MH_BATCH (COMPANY_ID);

create table mh_heuristic
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID        NUMERIC(10, 0) NOT NULL,
    CREATED_ON        bigint         NOT NULL,
    PARAMS            TEXT not null,
    IS_DELETED        BOOLEAN not null default false
);

create table mh_evaluation
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0)  NOT NULL,
    HEURISTIC_ID      NUMERIC(10, 0) NOT NULL,
    CREATED_ON        bigint         NOT NULL,
    PARAMS            TEXT not null,
    IS_DELETED        BOOLEAN not null default false
);

CREATE TABLE MH_EVENT
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    -- company_id can be null
    COMPANY_ID      NUMERIC(10, 0),
    CREATED_ON      bigint         NOT NULL,
    PERIOD          NUMERIC(6, 0)  not null ,
    EVENT           VARCHAR(50)    not null,
    PARAMS          TEXT     not null
);

CREATE INDEX MH_EVENT_PERIOD_IDX
    ON MH_EVENT (PERIOD);

-- mhbp

CREATE table mhbp_auth
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(50)     NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    PARAMS          TEXT            not null
);

CREATE INDEX mhbp_auth_company_id_idx
    ON mhbp_auth (COMPANY_ID);

CREATE table mhbp_api
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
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
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(50)     NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    PARAMS          TEXT            not null,
    STATUS          smallint        not null default 0
);

CREATE INDEX mhbp_kb_company_id_idx
    ON mhbp_kb (COMPANY_ID);

CREATE table mhbp_chapter
(
    ID                SERIAL PRIMARY KEY,
    VERSION           NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
    KB_ID           NUMERIC(10, 0)    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(100)    NOT NULL,
    DISABLED        BOOLEAN         not null default false,
    PARAMS          TEXT            not null,
    STATUS          smallint        not null default 0,
    PROMPT_COUNT    int             not null
);

CREATE UNIQUE INDEX mhbp_chapter_kb_id_code_idx
    ON mhbp_chapter (KB_ID, CODE);

CREATE table mhbp_chat
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    -- company_id can be null
    COMPANY_ID      NUMERIC(10, 0)  NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)  NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    NAME            VARCHAR(100)    NOT NULL,
    PARAMS          TEXT            not null
);

CREATE INDEX mhbp_chat_company_id_idx
    ON mhbp_chat (COMPANY_ID);

CREATE table mhbp_chat_log
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    -- company_id can be null
    COMPANY_ID      NUMERIC(10, 0)  NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)  NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    PARAMS          TEXT            not null
);

CREATE table mhbp_part
(
    ID               SERIAL PRIMARY KEY,
    VERSION          NUMERIC(10, 0)  NOT NULL,
    CHAPTER_ID       NUMERIC(10, 0)    NOT NULL,
    PARAMS           TEXT      not null
);

CREATE INDEX mhbp_part_chapter_id_idx
    ON mhbp_part (CHAPTER_ID);

CREATE table mhbp_answer
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    SESSION_ID      NUMERIC(10, 0)  NOT NULL,
    CHAPTER_ID      NUMERIC(10, 0)  NOT NULL,
    ANSWERED_ON     bigint          NOT NULL,
    Q_CODE          VARCHAR(50)     NOT NULL,
    STATUS          smallint        not null default 0,
    PARAMS          TEXT            not null,
    TOTAL           int             not null,
    FAILED          int             not null,
    SYSTEM_ERROR    int             not null
);

CREATE INDEX mhbp_answer_company_id_idx
    ON mhbp_answer (SESSION_ID);

CREATE table mhbp_session
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
    EVALUATION_ID   NUMERIC(10, 0)    NOT NULL,
    STARTED_ON      bigint          NOT NULL,
    PROVIDER_CODE   VARCHAR(50)     NOT NULL,
    FINISHED_ON     bigint,
    STATUS          smallint        not null default 0
);

CREATE INDEX mhbp_session_company_id_idx
    ON mhbp_session (COMPANY_ID);

CREATE table mhbp_evaluation
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
    API_ID          NUMERIC(10, 0)    NOT NULL,
    CHAPTER_IDS     VARCHAR(2048)   NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    CODE            VARCHAR(50)     NOT NULL
);

CREATE INDEX mhbp_evaluation_company_id_idx
    ON mhbp_evaluation (COMPANY_ID);


CREATE table mhbp_scenario_group
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0)  NOT NULL,
    COMPANY_ID      NUMERIC(10, 0)    NOT NULL,
    ACCOUNT_ID      NUMERIC(10, 0)    NOT NULL,
    CREATED_ON      bigint          NOT NULL,
    NAME            VARCHAR(250)     NOT NULL,
    DESCRIPTION     VARCHAR(1000)    NOT NULL
);

CREATE INDEX mhbp_scenario_group_account_id_idx
    ON mhbp_scenario_group (ACCOUNT_ID);

CREATE table mhbp_scenario
(
    ID                  SERIAL PRIMARY KEY,
    VERSION             NUMERIC(10, 0)  NOT NULL,
    ACCOUNT_ID          NUMERIC(10, 0)    NOT NULL,
    SCENARIO_GROUP_ID   NUMERIC(10, 0)    NOT NULL,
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
create table MH_COMM_CHANNEL
(
    ID                    SERIAL PRIMARY KEY,
    VERSION               NUMERIC(10, 0) NOT NULL,
    -- mh_company.UNIQUE_ID of the company issuing the channel.
    COMPANY_ID            NUMERIC(10, 0) NOT NULL,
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
    CREATED_BY_ACCOUNT_ID NUMERIC(10, 0) NOT NULL,
    -- NOT NULL => already activated. This column IS the single-use guarantee.
    ACTIVATED_ON          bigint,
    -- The account minted on activation. NULL until then.
    ACCOUNT_ID            NUMERIC(10, 0),
    -- Withdrawn by an operator before activation, or revoked after it.
    IS_DELETED            BOOLEAN        NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX mh_comm_channel_token_unq_idx
    ON MH_COMM_CHANNEL (TOKEN);

CREATE INDEX mh_comm_channel_company_id_idx
    ON MH_COMM_CHANNEL (COMPANY_ID);

CREATE INDEX mh_comm_channel_account_id_idx
    ON MH_COMM_CHANNEL (ACCOUNT_ID);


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
    ID          SERIAL PRIMARY KEY,
    VERSION     NUMERIC(5, 0) NOT NULL,
    CREATED_ON  bigint        NOT NULL,
    TOKEN_HASH  VARCHAR(100)  NOT NULL,
    IS_DELETED  BOOLEAN       NOT NULL DEFAULT FALSE,
    PARAMS      TEXT          NOT NULL
);

CREATE UNIQUE INDEX mh_license_artifact_token_hash_unq_idx
    ON MH_LICENSE_ARTIFACT (TOKEN_HASH);

CREATE TABLE mh_license_installation
(
    ID          SERIAL PRIMARY KEY,
    VERSION     NUMERIC(5, 0) NOT NULL,
    CREATED_ON  bigint        NOT NULL,
    PARAMS      TEXT          NOT NULL
);

CREATE TABLE MH_EXECUTION_GATE
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0) NOT NULL,
    SCOPE           VARCHAR(20)    NOT NULL,
    REF_KEY         VARCHAR(500)   NOT NULL,
    BLOCKED_UNTIL   bigint         NOT NULL,
    CREATED_ON      bigint         NOT NULL,
    REASON_CODE     VARCHAR(50)    NOT NULL,
    PARAMS          TEXT           NOT NULL
);

CREATE UNIQUE INDEX MH_EXECUTION_GATE_SCOPE_REF_KEY_UNQ_IDX
    ON MH_EXECUTION_GATE (SCOPE, REF_KEY);

-- A schedule: which SourceCode MH launches by itself, with which input values and at which times.
-- NEXT_FIRE_ON is the next occurrence in epoch millis, null when there is none.

CREATE TABLE MH_SCHEDULE
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0) NOT NULL,
    COMPANY_ID      NUMERIC(10, 0) NOT NULL,   -- MH_COMPANY.UNIQUE_ID
    ACCOUNT_ID      NUMERIC(10, 0) NOT NULL,
    NAME            VARCHAR(100)   NOT NULL,
    STATE           VARCHAR(20)    NOT NULL,
    NEXT_FIRE_ON    bigint,
    CREATED_ON      bigint         NOT NULL,
    UPDATED_ON      bigint         NOT NULL,
    PARAMS          TEXT           NOT NULL
);

CREATE UNIQUE INDEX MH_SCHEDULE_COMPANY_ID_NAME_UNQ_IDX
    ON MH_SCHEDULE (COMPANY_ID, NAME);

CREATE INDEX MH_SCHEDULE_STATE_NEXT_FIRE_ON_IDX
    ON MH_SCHEDULE (STATE, NEXT_FIRE_ON);

-- One record per occurrence of a schedule that came due, and per run started by hand.
-- (SCHEDULE_ID, KIND, SCHEDULED_ON) refuses a second record of one occurrence whatever the code does.

CREATE TABLE MH_SCHEDULE_RUN
(
    ID              SERIAL PRIMARY KEY,
    VERSION         NUMERIC(10, 0) NOT NULL,
    SCHEDULE_ID     NUMERIC(10, 0) NOT NULL,
    KIND            VARCHAR(10)    NOT NULL,
    SCHEDULED_ON    bigint         NOT NULL,
    STATE           VARCHAR(30)    NOT NULL,
    NEXT_ATTEMPT_ON bigint,
    EXEC_CONTEXT_ID NUMERIC(10, 0),
    CREATED_ON      bigint         NOT NULL,
    FINISHED_ON     bigint,
    PARAMS          TEXT           NOT NULL
);

CREATE UNIQUE INDEX MH_SCHEDULE_RUN_SCHEDULE_KIND_ON_UNQ_IDX
    ON MH_SCHEDULE_RUN (SCHEDULE_ID, KIND, SCHEDULED_ON);

CREATE INDEX MH_SCHEDULE_RUN_STATE_IDX
    ON MH_SCHEDULE_RUN (STATE);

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
    REC_KEY     VARCHAR(255) NOT NULL,
    BODY        TEXT NOT NULL,
    GEN         bigint NOT NULL,
    UPDATED_AT  bigint NOT NULL,
    CONSTRAINT UK_MH_META_STORAGE UNIQUE (COMPANY_ID, TYPE, REC_KEY)
);

CREATE INDEX mh_meta_storage_company_type_gen_idx ON MH_META_STORAGE(COMPANY_ID, TYPE, GEN);

CREATE TABLE MH_META_STORAGE_REGISTRY
(
    ID          bigint GENERATED BY DEFAULT AS IDENTITY (START WITH 1) PRIMARY KEY,
    VERSION     INT NOT NULL,
    COMPANY_ID  bigint NOT NULL,
    CREATED_ON  bigint NOT NULL,
    PARAMS      TEXT NOT NULL,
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
    REC_KEY     VARCHAR(255) NOT NULL,
    BODY        TEXT NOT NULL,
    GEN         bigint NOT NULL,
    UPDATED_AT  bigint NOT NULL,
    CONSTRAINT UK_MH_META_STORAGE_SYNTHETIC UNIQUE (COMPANY_ID, TYPE, REC_KEY)
);

CREATE INDEX mh_meta_storage_synthetic_company_type_gen_idx ON MH_META_STORAGE_SYNTHETIC(COMPANY_ID, TYPE, GEN);

insert into mh_gen_ids
(SEQUENCE_NAME, SEQUENCE_NEXT_VALUE)
values ('mh_meta_storage_synthetic_ids', 0);

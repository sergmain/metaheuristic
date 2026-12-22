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
    DATA                LONGBLOB,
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
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    UNIQUE_ID       INT UNSIGNED    NOT NULL,
    NAME            VARCHAR(50)   NOT NULL,
    PARAMS          MEDIUMTEXT null
);

CREATE UNIQUE INDEX mh_company_unique_id_unq_idx
    ON mh_company (UNIQUE_ID);

insert into mh_company
(id, version, UNIQUE_ID, name, params)
VALUES
(1, 0, 1, 'Management company', '');

-- !!! this insert must be executed after creating the management company immediately;

insert mh_gen_ids
(SEQUENCE_NAME, SEQUENCE_NEXT_VALUE)
select 'mh_ids', max(UNIQUE_ID) from mh_company;

create table mh_account
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    COMPANY_ID      INT UNSIGNED    NOT NULL,
    USERNAME varchar(30) NOT NULL,
    PASSWORD varchar(100) NOT NULL,
    ROLES varchar(100),
    PUBLIC_NAME varchar(100) NOT NULL,

    is_acc_not_expired BOOLEAN not null default true,
    is_not_locked BOOLEAN not null default false,
    is_cred_not_expired BOOLEAN not null default false,
    is_enabled BOOLEAN not null default false,

    mail_address varchar(100) ,
    PHONE varchar(100) ,
    PHONE_AS_STR varchar(100) ,

    CREATED_ON  bigint not null,
    UPDATED_ON  bigint not null,
    SECRET_KEY  varchar(25),
    TWO_FA      BOOLEAN not null default false
);

CREATE INDEX mh_account_company_id_idx
    ON mh_account (COMPANY_ID);

CREATE UNIQUE INDEX mh_account_username_unq_idx
    ON mh_account (USERNAME);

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
  UPDATE_TS   TIMESTAMP DEFAULT NULL ON UPDATE CURRENT_TIMESTAMP default CURRENT_TIMESTAMP,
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

CREATE INDEX mh_variable_name_idx
    ON mh_variable (NAME);

CREATE UNIQUE INDEX mh_variable_name_all_context_ids_unq_idx
    ON mh_variable (NAME, TASK_CONTEXT_ID, EXEC_CONTEXT_ID);

CREATE INDEX mh_variable_variable_bolb_id_unq_idx
    ON mh_variable (VARIABLE_BLOB_ID);

CREATE TABLE mh_variable_blob
(
    ID                  INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION             INT UNSIGNED    NOT NULL,
    DATA                LONGBLOB        not null
);

CREATE UNIQUE INDEX mh_variable_blob_variable_id_unq_idx
    ON mh_variable_blob (VARIABLE_ID);

-- its name is VARIABLE_GLOBAL, not GLOBAL_VARIABLE because I want these tables to be in the same spot in scheme;

CREATE TABLE mh_variable_global
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    NAME            VARCHAR(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin not null,
    UPLOAD_TS       TIMESTAMP NOT NULL ON UPDATE CURRENT_TIMESTAMP default CURRENT_TIMESTAMP,
    DATA            LONGBLOB        NOT NULL,
    FILENAME        VARCHAR(150),
    PARAMS          MEDIUMTEXT not null
);

CREATE UNIQUE INDEX mh_variable_global_name_unq_idx
    ON mh_variable_global (NAME);

CREATE TABLE mh_function_data
(
    ID              INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION         INT UNSIGNED    NOT NULL,
    FUNCTION_CODE    VARCHAR(100) not null,
    UPLOAD_TS       TIMESTAMP NOT NULL ON UPDATE CURRENT_TIMESTAMP default CURRENT_TIMESTAMP,
    DATA            LONGBLOB,
    PARAMS          MEDIUMTEXT not null
);

CREATE UNIQUE INDEX mh_function_data_function_code_unq_idx
    ON mh_function_data (FUNCTION_CODE);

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
    IS_COMPLETED                tinyint(1) not null default 0,
    FUNCTION_EXEC_RESULTS       MEDIUMTEXT,
    EXEC_CONTEXT_ID             NUMERIC(10, 0)   NOT NULL,
    EXEC_STATE                  tinyint(1) not null default 0,
    IS_RESULT_RECEIVED          tinyint(1) not null default 0,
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
    PARAMS          MEDIUMTEXT not null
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
    IS_LOCKED       BOOLEAN not null default false,
    IS_VALID        BOOLEAN not null default false
);

CREATE INDEX mh_source_company_id_idx
    ON mh_source_code (COMPANY_ID);

CREATE UNIQUE INDEX mh_source_code_uid_unq_idx
    ON mh_source_code (UID);

CREATE TABLE mh_exec_context
(
    ID                      INT UNSIGNED    NOT NULL AUTO_INCREMENT  PRIMARY KEY,
    VERSION                 INT UNSIGNED    NOT NULL,
    SOURCE_CODE_ID          INT UNSIGNED    NOT NULL,
    COMPANY_ID              INT UNSIGNED    NOT NULL,
    CREATED_ON              bigint NOT NULL,
    COMPLETED_ON            bigint,
    PARAMS                  LONGTEXT NOT NULL,
    IS_VALID                BOOLEAN  default false not null,
    STATE                   smallint not null default 0,
    ROOT_EXEC_CONTEXT_ID    INT UNSIGNED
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
    EXEC_STATE      tinyint(1) not null default 0,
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
    STATUS          tinyint(1)      NOT NULL default 0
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
    STATUS          tinyint(1)      NOT NULL default 0,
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
    STATUS          tinyint(1)      NOT NULL,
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

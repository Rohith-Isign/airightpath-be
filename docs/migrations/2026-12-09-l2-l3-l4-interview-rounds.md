# Interview rounds: L2 Technical, L3 Advanced Technical, L4 Managerial

Date: 2026-12-09

## Context

The old L3 (behavioural / HR) round is now **L4 Managerial**. A new **L3 Advanced Technical** round sits between L2 and
L4. L2 is kept to the basic-to-intermediate screen (paced toward `interview.l2.max-duration-minutes`, default 90 minutes, with no hard time cutoff, and
`interview.l2.top-level`, default `INTERMEDIATE`). L3 greets the candidate as a continuation of L2, is briefed with the
L2 evaluation, asks advanced and coding questions from the job description, and ends in a suitable / not suitable
verdict.

Enum values changed: `InterviewRound.L3_BEHAVIORAL` -> `L4_MANAGERIAL` (new: `L3_ADVANCED_TECHNICAL`) and
`PromptType.INTERVIEW_L3_BEHAVIORAL` -> `INTERVIEW_L4_MANAGERIAL` (new: `INTERVIEW_L3_ADVANCED_TECHNICAL`). Existing
rows still hold the old strings and would fail to load until they are renamed.

## Automatic development, staging, and production upgrade

With `dev`, `stage`, or `prod` selected (active or default profile), `DevInterviewRoundMigration` runs after Hibernate initializes the schema.
It widens the five round/prompt columns below to varchar where needed, preserves their nullability, and renames
legacy behavioural round values to L4 managerial values. `ddl-auto: update` can remain enabled; it does not rename
stored enum strings. Existing wide varchar columns are left unchanged, and the rename updates are repeatable.

Restart the backend with the `dev`, `stage`, or `prod` profile after building this change. The database user needs ALTER and UPDATE
privileges. The migration logs schema changes and the number of renamed rows. It stops startup with an actionable
error on missing columns, insufficient privileges, or conflicting old/L4 unique keys; it never deletes either
configuration to resolve a conflict. MySQL schema changes commit independently, so a failed run can leave earlier
steps applied; resolve the reported problem and restart to resume.

This automatic upgrade is disabled when `uat` is active, including alongside `dev`, `stage`, or `prod`. UAT
still requires the reviewed manual rollout below. Unit tests use a mocked database and do not run the
migration against a configured server.

## Safe rollout plan

1) Take a backup.
2) Run the SQL below **before** starting the new build (or in the same window): the app cannot read `L3_BEHAVIORAL`.
3) Deploy. `ddl-auto: update` does not alter existing column definitions.

## SQL

Hibernate may have created some of these columns as native MySQL `ENUM(...)`; an ENUM cannot accept the new value, so
convert to `varchar` first (a no-op if already varchar).

```sql
ALTER TABLE candidate_interview_schedule MODIFY interview_round varchar(32) NULL;
ALTER TABLE interview_template           MODIFY interview_round varchar(32) NOT NULL;
ALTER TABLE evaluation_category          MODIFY interview_round varchar(32) NULL;
ALTER TABLE role_requirement_set         MODIFY round varchar(32) NOT NULL;
-- job_prompt.prompt_type is already varchar(64): see migration-job-prompt-type-varchar.md

UPDATE candidate_interview_schedule SET interview_round = 'L4_MANAGERIAL' WHERE interview_round = 'L3_BEHAVIORAL';
UPDATE interview_template           SET interview_round = 'L4_MANAGERIAL' WHERE interview_round = 'L3_BEHAVIORAL';
UPDATE evaluation_category          SET interview_round = 'L4_MANAGERIAL' WHERE interview_round = 'L3_BEHAVIORAL';
UPDATE role_requirement_set         SET round           = 'L4_MANAGERIAL' WHERE round           = 'L3_BEHAVIORAL';
UPDATE job_prompt SET prompt_type = 'INTERVIEW_L4_MANAGERIAL' WHERE prompt_type = 'INTERVIEW_L3_BEHAVIORAL';
```

Table names above assume Spring's default naming; check with `SHOW TABLES` if your schema differs.

## Behaviour notes

- Candidates already on "L3 Done" in the admin pipeline appear as "L4 Done" after this (their completed round is L4).
- Jobs with a custom shared "Interview" prompt keep using it for L2 only. L3 and L4 use their own prompt or the
  built-in default, so a legacy shared technical prompt no longer makes them repeat L2.

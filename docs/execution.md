# Execution and Candidate Submission

Last reviewed: 2026-07-31

This document describes the implemented automated-test path, its authorization
boundary, and how test execution differs from candidate submission and final
completion.

## Responsibilities

The execution module evaluates the code currently present in a candidate's
running workspace. It does not:

- create a pristine test container;
- rebuild or replace the recruiter-prepared image;
- reset candidate files;
- stop the interactive workspace after a test run;
- finalize screen recording;
- mark the candidate attempt complete; or
- persist an execution-history collection.

Those boundaries are important. A candidate may run or submit tests repeatedly
while the fixed deadline is in the future. Only Finish Test or timeout ends the
attempt.

## Public Candidate Endpoints

Two endpoints invoke `TestCaseExecutionService`, but they have different
product semantics:

| Endpoint | Controller | Result persistence | Session lifecycle |
|---|---|---|---|
| `POST /api/execution/projects/{sessionId}/run` | `ExecutionController` | Returns the current `ExecutionResult`; does not update `lastSubmission*` | Remains `ACTIVE` |
| `POST /api/candidate/projects/{sessionId}/submit` | `ProjectController` | Returns `ExecutionResult`, then records its passed/total values and submission timing on `ProjectSession` | Remains `ACTIVE` |

Both endpoints require `ROLE_CANDIDATE`. The path value is a candidate
`ProjectSession.id`, even though the execution route retains the historical
parameter name `projectId`.

`ExecutionController.runTests` first resolves `CandidateRequestScope` from the
authenticated principal and calls:

```text
ProjectSessionService.getAuthorizedCandidateSession(
  sessionId,
  candidateEmail,
  tokenProjectId,
  tokenProjectAccessId,
  tokenTenantId
)
```

Only after that shared invitation/session check succeeds does it call
`TestCaseExecutionService.executeTests`.

`ProjectController.submitProject` uses the same authenticated scope. Its
ordering is deliberately:

```text
executeTests
  -> submitProjectSession(sessionId, scope, executionResult)
  -> return the same ExecutionResult
```

If test execution fails, latest-submission metrics are not advanced. If metric
persistence fails, the request does not report a false successful Submit.

## Authorization and Readiness Checks

Execution requires all of the following:

1. The candidate JWT is valid and has `CANDIDATE`.
2. JWT scope contains the same tenant, project, and exact `ProjectAccess.id`.
3. The project session exists in that tenant.
4. `ProjectSession.candidateEmail` matches the authenticated candidate,
   case-insensitively.
5. The current invitation remains active, OTP verified, and tied to the same
   `accessStartedAt`.
6. The session is canonical `ACTIVE`.
7. `expiresAt` exists and is in the future.
8. The recruiter project still exists in the same tenant.
9. `CandidateProjectReadinessService` confirms the project remains usable.
10. A `RUNNING` `TerminalSession` exists for this project session.

The terminal requirement produces conflict response:

```text
Open the challenge terminal before running tests.
```

This is intentional because tests must evaluate the candidate's current edited
workspace. The service must not silently fall back to a new image or a clean
archive.

A future-deadline legacy `SUBMITTED` row from the former submit-ends-attempt
behavior is normalized to `ACTIVE` by the candidate workspace/session path
before ordinary execution. `COMPLETED`, elapsed, revoked, mismatched, or
cross-invitation sessions cannot run tests.

## Workspace Selection

`TestCaseExecutionService` looks up the newest `RUNNING` terminal row by:

```text
tenantId + projectSessionId + status=RUNNING
```

For legacy data without tenant scope it uses the equivalent session/status
lookup. The stored container ID is then passed to Docker exec operations.

No container is created or removed by the execution service. Therefore:

- candidate edits are present during the tests;
- repeated Run/Submit operations see the latest filesystem state;
- terminal and preview remain available afterward;
- AI chat, recruiter chat, screen capture, and signalling remain active; and
- the workspace retains its original fixed deadline.

## Test Definition Source

Test definitions belong to the recruiter-owned `Project.testCases`, not to
`ProjectSession`. Candidate attempts reference the project instead of copying
mutable challenge configuration into the session document.

The stored map is converted with Jackson into a `TestSuite`. If no test map is
configured, conversion yields no tests, or the suite is empty, the service
returns a valid empty result:

```json
{
  "projectId": "candidate-session-id",
  "userId": "candidate@example.com",
  "results": [],
  "totalTests": 0,
  "passedTests": 0,
  "failedTests": 0,
  "executionTimeMs": 0,
  "public": true
}
```

An empty suite is not treated as a completed candidate attempt.

## Execution Ordering

Configured cases execute sequentially through Reactor `concatMap`. Sequential
ordering avoids one test racing another against shared files, processes, or
application state in the same candidate container.

The summary is calculated after every case returns:

```text
totalTests  = result count
passedTests = results where passed=true
failedTests = totalTests - passedTests
executionTimeMs = wall-clock duration for the complete suite
```

The service does not persist individual result rows. `/submit` copies only the
latest aggregate passed/total values into the candidate session for recruiter
Results.

## Supported Test Types

### Command

`command` executes the recruiter-configured command through Docker exec in the
candidate container. A missing command returns a failed test result rather
than executing an empty shell line.

When `expectedBodyContains` is configured, stdout must contain that value.
Otherwise successful command execution is treated as a pass by the current
adapter.

### File existence

`file_exists` and `file exists` check:

```text
/workspace/{configuredPath}
```

The result reports either `File exists` or a safe file-not-found message.
Path safety remains part of the execution/container security boundary; test
definitions are recruiter-owned and must not become candidate-controlled
shell input.

### HTTP

`http` builds a `curl` request that runs inside the candidate container. It
supports:

- configured method, defaulting to `GET`;
- endpoint;
- query parameters;
- multipart request parameters;
- text or JSON payload for `POST`, `PUT`, and `PATCH`;
- expected HTTP status;
- expected output using exact or contains matching.

The adapter separates the response body from a trailing
`HTTP_STATUS:{code}` marker. Connection or curl failure becomes a failed
test-case result rather than an unhandled parse exception.

## Hidden-Test Projection

Every result inherits `TestCase.isPublic`. For a private test, the service
replaces candidate-visible identity and diagnostics with:

```text
Hidden Test Case
Hidden test case passed
```

or:

```text
Hidden Test Case
Hidden test case failed
```

The response must not reveal the private command, path, expected status,
expected output, or raw container output.

## ExecutionResult Contract

`ExecutionResult` contains:

| Field | Meaning |
|---|---|
| `projectId` | Candidate session ID retained under the legacy field name |
| `userId` | Authenticated candidate email |
| `results` | Ordered test-case results |
| `totalTests` | Number of executed tests |
| `passedTests` | Passing-test count |
| `failedTests` | Failing-test count |
| `executionTimeMs` | Complete suite wall-clock duration |
| `public` | Top-level visibility flag; currently defaults true |

Each `TestCaseResult` contains test ID, projected test name, pass/fail,
candidate-safe message, execution duration, and public/private flag.

## Repeatable Submit Persistence

After `/submit` obtains an `ExecutionResult`,
`ProjectSessionService.recordSubmission` sets:

```text
lastSubmissionAt = current server time
lastSubmissionPassedTests = ExecutionResult.passedTests
lastSubmissionTotalTests = ExecutionResult.totalTests
lastSubmissionElapsedSeconds =
  max(0, seconds(accessStartedAt or createdAt -> lastSubmissionAt))
updatedAt = current server time
```

It deliberately does not modify:

- `status`;
- `submittedAt`;
- `expiresAt`;
- `elapsedSeconds`;
- recording state; or
- terminal/container state.

A later Submit replaces these four latest-result fields. The backend does not
append an unbounded result history.

## Finish and Timeout Are Separate

`POST /api/candidate/projects/{sessionId}/finish` is not an execution endpoint.
It accepts an active scoped attempt, stops the candidate runtime, and persists:

```text
status = COMPLETED
submittedAt = current server time
```

The browser flushes/finalizes capture before calling Finish. The finish service
is safe for an already `COMPLETED` row and accepts a legacy `SUBMITTED` row for
migration compatibility. Candidate UI uses Finish only before the deadline;
the backend timeout endpoint remains the deadline-specific path.

`POST /api/candidate/projects/{sessionId}/timeout` is allowed only when
`expiresAt` is at or before server time. It finalizes any remaining recording,
stops the runtime, persists `SUBMITTED`, and uses `expiresAt` as
`submittedAt`. Product access projection maps this terminal timeout state to
`COMPLETED`.

The 30-second scheduler marks an elapsed `ACTIVE` row `EXPIRED` only when the
browser did not complete the timeout workflow.

## Recruiter Results Projection

Recruiter access endpoints do not return raw `ProjectSession`. They project the
newest ordinary submission into sanitized `ProjectAccessResponse` fields:

- `lastSubmissionAt`;
- `lastSubmissionPassedTests`;
- `lastSubmissionTotalTests`; and
- `lastSubmissionElapsedSeconds`.

`completedAt` is independent terminal completion time. It must not be inferred
from `lastSubmissionAt`, because a candidate can submit many times and continue
working.

## Failure and Logging Rules

- Logs include session identifiers and controlled failure messages, never
  candidate source, hidden expected values, JWTs, environment values, or raw
  provider/storage secrets.
- Expected authorization/deadline/readiness failures use `ApiException`.
- A missing running terminal is a conflict, not a reason to build a container.
- Execution failure does not stop the interactive candidate workspace.
- No successful response may be returned before required latest-result
  persistence completes for `/submit`.

## Verification Coverage

The focused test surface includes:

- `ProjectControllerSubmissionTest`: tests execute before result persistence
  and the same `ExecutionResult` is returned.
- `ProjectSessionServiceTest.repeatedSubmissionsUpdateLatestResultAndKeepSessionActive`:
  a later Submit replaces result metrics and status remains `ACTIVE`.
- `ProjectSessionServiceTest.finishingActiveSessionStopsRuntimeAndMarksItCompleted`:
  Finish stops the runtime and persists `COMPLETED`.
- Recruiter controller/DTO tests: latest metrics and terminal completion are
  projected independently.

The full backend suite passed on 2026-07-31 with 260 tests, zero failures,
errors, or skips.

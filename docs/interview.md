# Java-Level Module Deep Dive: `interview`

This document provides the exact line-by-line, code-block style explanation of the **Interview** module. This is a highly focused module responsible for storing and retrieving the real-time chat messages sent between a Recruiter and a Candidate during a live coding interview.

Note: The actual real-time delivery of these messages is handled via WebSockets on the frontend (or via a separate socket namespace). This module serves purely as the persistent history layer (the REST API).

---

## 1. `InterviewChatController.java`

Exposes the HTTP endpoints to fetch and save chat messages.

```java
@RestController
@RequestMapping("/api/interview/chat")
@RequiredArgsConstructor
public class InterviewChatController {

    private final InterviewChatRepository chatRepository;
```
*   Standard Spring MVC Controller. It bypasses a Service layer entirely and injects the `InterviewChatRepository` directly, as the logic is pure CRUD.

```java
    @GetMapping("/{projectId}/{candidateEmail}")
    public Flux<InterviewChat> getChatHistory(
            @PathVariable String projectId,
            @PathVariable String candidateEmail) {
        return chatRepository.findByProjectIdAndCandidateEmailOrderByTimestampAsc(projectId, candidateEmail);
    }
```
*   `getChatHistory()`: Fetches the entire conversation between a specific recruiter project and a specific candidate.
*   Returns a `Flux<InterviewChat>`, which streams the list of messages asynchronously. The `OrderByTimestampAsc` in the repository method ensures the chat history is returned in chronological order (oldest to newest).

```java
    @PostMapping
    public Mono<InterviewChat> saveMessage(@RequestBody InterviewChat chat) {
        if (chat.getTimestamp() == null) {
            chat.setTimestamp(Instant.now());
        }
        return chatRepository.save(chat);
    }
}
```
*   `saveMessage()`: Persists a new message. If the frontend forgets to provide a timestamp, the server forcefully injects `Instant.now()` to ensure accurate ordering.

---

## 2. `InterviewChat.java`

The MongoDB document entity representing a single chat bubble.

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "interview_chats")
public class InterviewChat {
    @Builder.Default
    private int active = 1;
```
*   Uses Lombok for boilerplate.
*   `active = 1`: Standard soft-delete flag used across the Mutex platform.

```java
    @Id
    private String id;

    private String projectId; // Recruiter's project ID
    private String candidateEmail;

    private Sender sender;
    private String message;
    private Instant timestamp;

    public enum Sender {
        RECRUITER,
        CANDIDATE
    }
}
```
*   **Keys**: It uses a composite logical key of `projectId` + `candidateEmail` to tie a chat room to a specific candidate's session.
*   **Enum**: The `Sender` enum strictly limits the `sender` field to either `RECRUITER` or `CANDIDATE`, which the frontend uses to align chat bubbles (e.g., left vs right).

---

## 3. `InterviewChatRepository.java`

The data access layer.

```java
public interface InterviewChatRepository extends ReactiveMongoRepository<InterviewChat, String> {
    @Query(value = "{ 'projectId': ?0, 'candidateEmail': ?1, 'active': 1 }", sort = "{ 'timestamp': 1 }")
    Flux<InterviewChat> findByProjectIdAndCandidateEmailOrderByTimestampAsc(String projectId, String candidateEmail);
```
*   Custom `@Query`: This is the engine behind `getChatHistory()`.
*   It explicitly filters out deleted messages (`'active': 1`).
*   `sort = "{ 'timestamp': 1 }"`: Instructs the MongoDB engine to sort the results ascending (1) by the `timestamp` field.

```java
    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<InterviewChat> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<InterviewChat> findAll();
}
```
*   Overrides the default Spring Data MongoDB methods (`findById`, `findAll`) with custom `@Query` annotations to enforce the soft-delete (`'active': 1`) rule globally.

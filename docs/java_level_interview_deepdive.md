# Java-Level Module Deep Dive: `interview`

The **Interview** module is currently the most lightweight module in the backend. It is responsible for handling the real-time chat/messaging functionality that allows Recruiters to message Candidates directly during an active assessment, or for logging chat interactions between the Candidate and the AI Copilot.

---

## 1. `InterviewChat.java` (The Entity)

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "interview_chats")
public class InterviewChat {
    @Builder.Default
    private int active = 1;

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
*   `@Document`: Maps this Java class to the `interview_chats` collection in MongoDB.
*   `active = 1`: The soft-delete flag we added globally across the application.
*   `projectId` & `candidateEmail`: These two fields form the composite relationship. An interview chat session isn't tied to a specific "Chat Room ID", it's tied to the combination of the `Project` the candidate is taking and the `Email` of that specific candidate.
*   `enum Sender`: Restricts the sender to either a Recruiter or a Candidate (which also encompasses the AI speaking on the candidate's/platform's behalf).

---

## 2. `InterviewChatRepository.java` (The Data Access Layer)

```java
public interface InterviewChatRepository extends ReactiveMongoRepository<InterviewChat, String> {
    
    @Query(value = "{ 'projectId': ?0, 'candidateEmail': ?1, 'active': 1 }", sort = "{ 'timestamp': 1 }")
    Flux<InterviewChat> findByProjectIdAndCandidateEmailOrderByTimestampAsc(String projectId, String candidateEmail);
```
*   `ReactiveMongoRepository`: Because this extends the Reactive repository, all database calls return non-blocking `Mono` (0 or 1 item) or `Flux` (0 to N items).
*   `@Query`: We override the default Spring Data generation to enforce our `active: 1` soft-delete rule.
*   `sort = "{ 'timestamp': 1 }"`: We tell MongoDB to sort the chat messages in ascending order (oldest to newest) exactly as a messaging app like iMessage or WhatsApp would render them.
*   `?0` and `?1`: These are positional parameters that map to `projectId` and `candidateEmail`.

---

## 3. `InterviewChatController.java` (The API)

```java
@RestController
@RequestMapping("/api/interview/chat")
@RequiredArgsConstructor
public class InterviewChatController {

    private final InterviewChatRepository chatRepository;
```
*   There is no `Service` class in this module! Because the logic is currently just simple CRUD operations without complex business rules, the Controller directly injects the Repository. This prevents unnecessary boilerplate.

```java
    @GetMapping("/{projectId}/{candidateEmail}")
    public Flux<InterviewChat> getChatHistory(
            @PathVariable String projectId,
            @PathVariable String candidateEmail) {
        return chatRepository.findByProjectIdAndCandidateEmailOrderByTimestampAsc(projectId, candidateEmail);
    }
```
*   When a recruiter clicks on a candidate's profile in their dashboard, the frontend fires a `GET` request here.
*   It immediately returns a `Flux` stream of all messages back to the frontend to render the chat history box.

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
*   When a message is typed and "Send" is pressed, the frontend POSTs the JSON payload here.
*   If the frontend forgot to attach a timestamp (or to prevent client-side time manipulation), the backend forces the `timestamp` to `Instant.now()`.
*   `.save(chat)` persists it to MongoDB and returns the saved object (including the newly generated MongoDB `_id`).

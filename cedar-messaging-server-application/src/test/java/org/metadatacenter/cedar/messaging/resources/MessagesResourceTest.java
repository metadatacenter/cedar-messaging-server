package org.metadatacenter.cedar.messaging.resources;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.metadatacenter.messaging.model.PersistentMessageRecipientType;
import org.metadatacenter.messaging.model.PersistentMessageSender;
import org.metadatacenter.messaging.model.PersistentMessageSenderProcessId;
import org.metadatacenter.messaging.model.PersistentMessageSenderType;
import org.metadatacenter.messaging.model.PersistentUserMessage;
import org.metadatacenter.messaging.model.PersistentUserMessageNotificationStatus;
import org.metadatacenter.messaging.model.PersistentUserMessageReadStatus;
import org.metadatacenter.server.cache.user.UserSummaryCache;
import org.metadatacenter.server.security.model.user.CedarUserSummary;
import org.metadatacenter.util.test.TestAuthUtil;

import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.GenericType;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.metadatacenter.constant.HttpConstants.CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON;

public class MessagesResourceTest extends AbstractMessagingServerResourceTest {

  @BeforeAll
  public static void oneTimeSetUp() {
  }

  @BeforeEach
  public void setUp() {
  }

  @AfterEach
  public void tearDown() {
  }

  @Test
  public void nullAndNonJsonMessagesAreRefusedBeforeStorage() {
    long before = messageCountForUser2();
    try (Response response = client.target(baseUrlMessages).request().header("Authorization", authHeader1)
        .post(Entity.json("null"))) {
      Assertions.assertEquals(400, response.getStatus());
      Map<String, Object> error = response.readEntity(new GenericType<>() {});
      Assertions.assertEquals(400, error.get("statusCode"));
    }
    Map<String, Object> validMessage = Map.of("subject", "Must not be sent", "body", "Rejected media type",
        "to", Map.of("recipientType", "user", "@id", cedarConfig.getTestUsers().getTestUser2().getId()));
    for (String type : List.of("text/plain", "application/xml", CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON)) {
      try (Response response = client.target(baseUrlMessages).request().header("Authorization", authHeader1)
          .post(Entity.entity(org.metadatacenter.util.json.JsonMapper.STRICT_MAPPER.valueToTree(validMessage).toString(), type))) {
        Assertions.assertEquals(415, response.getStatus(), type);
        Map<String, Object> error = response.readEntity(new GenericType<>() {});
        Assertions.assertEquals(415, error.get("statusCode"));
      }
      Assertions.assertEquals(before, messageCountForUser2(), "unsupported media must not send a message");
    }
  }

  private long messageCountForUser2() {
    try (Response response = client.target(baseUrlMessages + "?limit=1").request()
        .header("Authorization", authHeader2).get()) {
      Assertions.assertEquals(200, response.getStatus());
      return response.readEntity(com.fasterxml.jackson.databind.JsonNode.class).path("totalCount").asLong();
    }
  }

  @Test
  public void sendFromUser1ToUser2() {
    String url = baseUrlMessages;
    Map<String, Object> content = new HashMap<>();
    content.put("subject", "Test message from Test User 1 to Test User 2");
    content.put("body", "Test message content\nSecond line!\n\nThe CEDAR Team");

    Map<String, Object> to = new HashMap<>();
    to.put("recipientType", PersistentMessageRecipientType.USER.getValue());
    to.put("@id", cedarConfig.getTestUsers().getTestUser2().getId());
    content.put("to", to);

    Entity postContent = Entity.entity(content, MediaType.APPLICATION_JSON);
    Response response = client.target(url).request().header("Authorization", authHeader1).post(postContent);
    Assertions.assertEquals(Status.CREATED.getStatusCode(), response.getStatus());
    Assertions.assertNotNull(response.getHeaderString(HttpHeaders.LOCATION));
    Assertions.assertNotNull(response.getHeaderString(HttpHeaders.ETAG));
    Assertions.assertEquals(MediaType.APPLICATION_JSON, response.getHeaderString(HttpHeaders.CONTENT_TYPE));
    assertSentBy(response, "user", cedarConfig.getTestUsers().getTestUser1().getId(), null);
  }

  @Test
  public void sendFromCedarAdminToUser1() {
    String url = baseUrlMessages;
    Map<String, Object> content = new HashMap<>();
    content.put("subject", "Test message from Cedar Admin to Test User 1");
    content.put("body", "Test message content\nSecond line!\n\nThe CEDAR Team");

    Map<String, Object> to = new HashMap<>();
    to.put("recipientType", PersistentMessageRecipientType.USER.getValue());
    to.put("@id", cedarConfig.getTestUsers().getTestUser1().getId());
    content.put("to", to);

    Entity postContent = Entity.entity(content, MediaType.APPLICATION_JSON);
    Response response = client.target(url).request().header("Authorization", authHeaderAdmin).post(postContent);
    Assertions.assertEquals(Status.CREATED.getStatusCode(), response.getStatus());
    Assertions.assertEquals(MediaType.APPLICATION_JSON, response.getHeaderString(HttpHeaders.CONTENT_TYPE));
    assertSentBy(response, "user", TestAuthUtil.getAdminUser(cedarConfig).getId(), null);
  }

  /**
   * A sender whose display name cannot be resolved leaves the name out, rather than failing.
   *
   * <p>{@code UserSummaryCache.getUser} answers null for an id it cannot resolve — a deleted account,
   * or the user server being unreachable — and that answer was dereferenced. A listing builds one
   * extract per message, so one unresolvable sender turned the whole of GET /messages into a 500.
   *
   * <p>Driven through a sender carrying no id, which reaches the same null answer without a lookup,
   * so the suite stays free of any backend. The branch it proves is the one an unresolvable id takes.
   */
  @Test
  public void aSenderWithNoResolvableSummaryYieldsNoScreenName() {
    PersistentMessageSender sender = new PersistentMessageSender();
    sender.setSenderType(PersistentMessageSenderType.USER);
    sender.setCid(null);

    Assertions.assertNull(MessagesResource.senderScreenName(sender));
    Assertions.assertNull(MessagesResource.senderScreenName(null));
  }

  /**
   * Patching a message belonging to someone else is refused as forbidden, not unauthorized. The
   * caller is identified and simply does not own the message; a 401 tells them to authenticate
   * again, which cannot help.
   */
  /**
   * A message body accepts what the request declares and nothing else. Reading it used to wrap
   * Jackson's rejection in a processing exception, which carries the server's own failure status, so
   * a misspelled property was answered 500. The patch body accepts the notification status alone,
   * and used to answer 200 to a patch that named something else and changed nothing.
   */
  @Test
  public void aMessageWriteRefusesPropertiesItDoesNotAccept() {
    Map<String, Object> to = new HashMap<>();
    to.put("recipientType", PersistentMessageRecipientType.USER.getValue());
    to.put("@id", cedarConfig.getTestUsers().getTestUser2().getId());

    Map<String, Object> withAnUnknownProperty = new HashMap<>();
    withAnUnknownProperty.put("subject", "Test message with a property the request does not declare");
    withAnUnknownProperty.put("body", "It should be refused as a bad request.");
    withAnUnknownProperty.put("to", to);
    withAnUnknownProperty.put("notificationStatus", "notified");

    Response posted = client.target(baseUrlMessages).request()
        .header("Authorization", authHeader1)
        .post(Entity.entity(withAnUnknownProperty, MediaType.APPLICATION_JSON));
    Assertions.assertEquals(Status.BAD_REQUEST.getStatusCode(), posted.getStatus(),
        "a message carrying an undeclared property should be a bad request");

    Map<String, Object> content = new HashMap<>();
    content.put("subject", "Test message whose patch will name the wrong property");
    content.put("body", "Its recipient will patch it.");
    content.put("to", to);
    Response created = client.target(baseUrlMessages).request()
        .header("Authorization", authHeader1)
        .post(Entity.entity(content, MediaType.APPLICATION_JSON));
    Assertions.assertEquals(Status.CREATED.getStatusCode(), created.getStatus());
    String etag = created.getHeaderString(HttpHeaders.ETAG);
    Assertions.assertNotNull(etag);
    Map<String, Object> message = created.readEntity(new GenericType<>() {
    });
    String messageId = (String) message.get("id");

    Response patched = client.target(baseUrlMessages + "/" + URLEncoder.encode(messageId, StandardCharsets.UTF_8))
        .request()
        .header("Authorization", authHeader2)
        .header(HttpHeaders.IF_MATCH, etag)
        .method("PATCH", Entity.entity(Map.of("notificationStauts", "notified"),
            CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON));
    Assertions.assertEquals(Status.BAD_REQUEST.getStatusCode(), patched.getStatus(),
        "a patch naming a property the endpoint does not accept should be a bad request");
  }

  @Test
  public void patchingAnotherUsersMessageIsForbidden() {
    Map<String, Object> content = new HashMap<>();
    content.put("subject", "Test message whose recipient is Test User 2");
    content.put("body", "Only its recipient may patch it.");

    Map<String, Object> to = new HashMap<>();
    to.put("recipientType", PersistentMessageRecipientType.USER.getValue());
    to.put("@id", cedarConfig.getTestUsers().getTestUser2().getId());
    content.put("to", to);

    Response created = client.target(baseUrlMessages).request()
        .header("Authorization", authHeader1)
        .post(Entity.entity(content, MediaType.APPLICATION_JSON));
    Assertions.assertEquals(Status.CREATED.getStatusCode(), created.getStatus());
    String etag = created.getHeaderString(HttpHeaders.ETAG);
    Map<String, Object> message = created.readEntity(new GenericType<>() {
    });
    String messageId = (String) message.get("id");
    Assertions.assertNotNull(messageId, "the created message should carry an id: " + message);

    // User 1 sent it, so it belongs to user 2. The sender is not its owner either.
    Response patched = client.target(baseUrlMessages + "/" + URLEncoder.encode(messageId, StandardCharsets.UTF_8))
        .request()
        .header("Authorization", authHeader1)
        .header(HttpHeaders.IF_MATCH, etag)
        .method("PATCH", Entity.entity(Map.of("notificationStatus", "notified"),
            CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON));
    Assertions.assertEquals(Status.FORBIDDEN.getStatusCode(), patched.getStatus());
  }

  /**
   * Concurrent first messages to the same new recipient all succeed.
   *
   * <p>A send looks for the recipient, sender and user rows and inserts whichever are missing. Two
   * sends naming a recipient for the first time both found nothing and both inserted, and the unique
   * constraints on cid failed the loser — a 500 for a request that had done nothing wrong. The rows
   * are database-generated ids, so that insert is issued as the entity is persisted rather than at
   * commit, which puts the violation inside the request and leaves the session unusable.
   *
   * <p>Aimed at a recipient no earlier test has used, so every request in the burst races on the same
   * three rows rather than finding them already there.
   */
  @Test
  public void concurrentFirstMessagesToANewRecipientAllSucceed() throws Exception {
    String newRecipientId = "https://metadatacenter.orgx/users/11111111-2222-3333-4444-999999999999";
    CedarUserSummary summary = new CedarUserSummary();
    summary.setId(newRecipientId);
    summary.setScreenName("Brand New Recipient");
    UserSummaryCache.getInstance().put(summary);

    int concurrent = 6;
    ExecutorService pool = Executors.newFixedThreadPool(concurrent);
    CountDownLatch releaseTogether = new CountDownLatch(1);
    List<Future<Integer>> statuses = new ArrayList<>();
    try {
      for (int i = 0; i < concurrent; i++) {
        int n = i;
        statuses.add(pool.submit(() -> {
          Map<String, Object> content = new HashMap<>();
          content.put("subject", "concurrent first message " + n);
          content.put("body", "body");
          Map<String, Object> to = new HashMap<>();
          to.put("recipientType", PersistentMessageRecipientType.USER.getValue());
          to.put("@id", newRecipientId);
          content.put("to", to);

          releaseTogether.await();
          return client.target(baseUrlMessages).request()
              .header("Authorization", authHeader1)
              .post(Entity.entity(content, MediaType.APPLICATION_JSON))
              .getStatus();
        }));
      }
      releaseTogether.countDown();
      for (Future<Integer> status : statuses) {
        Assertions.assertEquals(Status.CREATED.getStatusCode(), status.get(60, TimeUnit.SECONDS),
            "every concurrent send to a new recipient should succeed");
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  public void sendFromProcessToUser2() throws Exception {
    String url = baseUrlMessages;
    Map<String, Object> content = new HashMap<>();
    content.put("subject", "Test message from Process to Test User 2");
    content.put("body", "Test message content\nSecond line!\n\nThe CEDAR Team");

    Map<String, Object> to = new HashMap<>();
    to.put("recipientType", PersistentMessageRecipientType.USER.getValue());
    to.put("@id", cedarConfig.getTestUsers().getTestUser2().getId());
    content.put("to", to);

    Map<String, Object> from = new HashMap<>();
    from.put("senderType", PersistentMessageSenderType.PROCESS.getValue());
    from.put("processId", PersistentMessageSenderProcessId.SUBMISSION_NCBI.getValue());
    content.put("from", from);

    Entity postContent = Entity.entity(content, MediaType.APPLICATION_JSON);
    Response response = client.target(url).request().header("Authorization", authHeaderAdmin).post(postContent);
    Assertions.assertEquals(Status.CREATED.getStatusCode(), response.getStatus());
    Assertions.assertEquals(MediaType.APPLICATION_JSON, response.getHeaderString(HttpHeaders.CONTENT_TYPE));
    String processSender = assertSentBy(response, "process", null, "submission.NCBI");
    Assertions.assertTrue(MessageStore.processSenders("SUBMISSION_NCBI").contains(processSender), processSender);
  }

  @Test
  public void getMessageReturnsNotFoundForbiddenAndOkWithEtag() {
    Map<String, Object> content = Map.of(
        "subject", "Single read test",
        "body", "Body for GET /messages/{id}",
        "to", Map.of(
            "recipientType", PersistentMessageRecipientType.USER.getValue(),
            "@id", cedarConfig.getTestUsers().getTestUser2().getId()));
    Response created = client.target(baseUrlMessages).request()
        .header("Authorization", authHeader1)
        .post(Entity.entity(content, MediaType.APPLICATION_JSON));
    Assertions.assertEquals(Status.CREATED.getStatusCode(), created.getStatus());
    String location = created.getHeaderString(HttpHeaders.LOCATION);
    Assertions.assertNotNull(location);

    try (Response missing = client.target(baseUrlMessages + "/" + URLEncoder.encode("https://repo.metadatacenter.orgx/messages/00000000-0000-0000-0000-000000000000", StandardCharsets.UTF_8))
        .request().header("Authorization", authHeader2).get()) {
      Assertions.assertEquals(Status.NOT_FOUND.getStatusCode(), missing.getStatus());
    }

    try (Response forbidden = client.target(location).request()
        .header("Authorization", authHeader1).get()) {
      Assertions.assertEquals(Status.FORBIDDEN.getStatusCode(), forbidden.getStatus());
    }

    try (Response ok = client.target(location).request()
        .header("Authorization", authHeader2).get()) {
      Assertions.assertEquals(Status.OK.getStatusCode(), ok.getStatus());
      Assertions.assertNotNull(ok.getHeaderString(HttpHeaders.ETAG));
    }
  }

  @Test
  public void messageRevisionReflectsReadAndNotificationStates() {
    PersistentUserMessage pum = new PersistentUserMessage();
    pum.setReadStatus(PersistentUserMessageReadStatus.UNREAD);
    pum.setNotificationStatus(PersistentUserMessageNotificationStatus.NOTNOTIFIED);
    Assertions.assertEquals(1L, MessagesResource.messageRevision(pum));

    pum.setNotificationStatus(PersistentUserMessageNotificationStatus.NOTIFIED);
    Assertions.assertEquals(2L, MessagesResource.messageRevision(pum));

    pum.setReadStatus(PersistentUserMessageReadStatus.READ);
    pum.setNotificationStatus(PersistentUserMessageNotificationStatus.NOTNOTIFIED);
    Assertions.assertEquals(3L, MessagesResource.messageRevision(pum));

    pum.setNotificationStatus(PersistentUserMessageNotificationStatus.NOTIFIED);
    Assertions.assertEquals(4L, MessagesResource.messageRevision(pum));
  }

  /** Asserts who the sent message names as its sender, and returns the sender's identifier. */
  private static String assertSentBy(Response response, String senderType, String id, String processId) {
    Map<String, Object> message = response.readEntity(new GenericType<>() {
    });
    @SuppressWarnings("unchecked")
    Map<String, Object> from = (Map<String, Object>) message.get("from");
    Assertions.assertNotNull(from, message.toString());
    Assertions.assertEquals(senderType, from.get("senderType"), from.toString());
    if (id != null) {
      Assertions.assertEquals(id, from.get("id"), from.toString());
    }
    Assertions.assertEquals(processId, from.get("processId"), from.toString());
    return (String) from.get("id");
  }

}

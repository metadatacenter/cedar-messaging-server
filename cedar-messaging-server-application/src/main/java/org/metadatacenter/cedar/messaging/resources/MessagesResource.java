package org.metadatacenter.cedar.messaging.resources;

import org.jspecify.annotations.Nullable;
import com.codahale.metrics.annotation.Timed;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.dropwizard.hibernate.UnitOfWork;
import io.dropwizard.jersey.PATCH;
import org.metadatacenter.util.http.CedarError;
import org.metadatacenter.config.CedarConfig;
import org.metadatacenter.error.CedarErrorKey;
import org.metadatacenter.exception.CedarException;
import org.metadatacenter.http.CedarResponseStatus;
import org.metadatacenter.messaging.dao.*;
import org.metadatacenter.messaging.model.*;
import org.metadatacenter.model.CedarResourceType;
import org.metadatacenter.rest.assertion.noun.CedarParameter;
import org.metadatacenter.rest.context.CedarRequestContext;
import org.metadatacenter.server.RevisionPrecondition;
import org.metadatacenter.server.cache.user.UserSummaryCache;
import org.metadatacenter.server.security.model.auth.CedarPermission;
import org.metadatacenter.server.security.model.user.CedarUser;
import org.metadatacenter.server.security.model.user.CedarUserSummary;
import org.metadatacenter.util.http.CedarResponse;
import org.metadatacenter.util.http.PagedQuery;
import org.metadatacenter.util.http.RevisionPreconditionParser;
import org.slf4j.Logger;
import org.metadatacenter.util.http.CedarUrlUtil;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.time.ZonedDateTime;
import java.util.*;

import static org.metadatacenter.constant.CedarPathParameters.PP_ID;
import static org.metadatacenter.constant.CedarQueryParameters.QP_LIMIT;
import static org.metadatacenter.constant.CedarQueryParameters.QP_NOTIFICATION_STATUS;
import static org.metadatacenter.constant.CedarQueryParameters.QP_OFFSET;
import static org.metadatacenter.constant.HttpConstants.CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON;
import static org.metadatacenter.rest.assertion.GenericAssertions.LoggedIn;

@Path("/messages")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Messages")
@SecurityRequirement(name = "api_key")
public class MessagesResource extends AbstractMessagingResource {

  private static final Logger log = LoggerFactory.getLogger(MessagesResource.class);
  static final int DEFAULT_PAGE_SIZE = 100;
  static final int MAX_PAGE_SIZE = 500;
  private final PersistentUserDAO userDAO;
  private final PersistentMessageDAO messageDAO;
  private final PersistentUserMessageDAO userMessageDAO;
  private final PersistentMessageSenderDAO messageSenderDAO;
  private final PersistentMessageRecipientDAO messageRecipientDAO;

  public MessagesResource(CedarConfig cedarConfig, PersistentUserDAO userDAO, PersistentMessageDAO messageDAO,
                          PersistentUserMessageDAO userMessageDAO, PersistentMessageSenderDAO messageSenderDAO,
                          PersistentMessageRecipientDAO messageRecipientDAO) {
    super(cedarConfig);
    this.userDAO = userDAO;
    this.messageDAO = messageDAO;
    this.userMessageDAO = userMessageDAO;
    this.messageSenderDAO = messageSenderDAO;
    this.messageRecipientDAO = messageRecipientDAO;
  }

  @GET
  @Timed
  @UnitOfWork
  @Operation(summary = "List the caller's messages",
      description = "Return a page of the caller's messages, newest first, along with the same counts the "
          + "summary reports. Follow `paging.next` for the rest. A sender whose display name cannot be "
          + "resolved — a deleted account, or the user server being unreachable — is returned without one "
          + "rather than failing the listing.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "The caller's messages, with total, unread and not-notified counts",
          content = @Content(schema = @Schema(ref = "#/components/schemas/MessagePage"))),
      @ApiResponse(responseCode = "400", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "The notification status is not one of the accepted values, or the limit or offset is out of range"),
      @ApiResponse(responseCode = "401", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Unauthorized"),
      @ApiResponse(responseCode = "500", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Internal server error")
  })
  public Response getMessages(
      @Parameter(description = "Return only messages in this notification state. Omit it for all of them.",
          schema = @Schema(allowableValues = {"notnotified", "notified"}))
      @QueryParam(QP_NOTIFICATION_STATUS) Optional<String> notificationStatus,
      @Parameter(description = "How many messages to return, from 1 to " + MAX_PAGE_SIZE + ". Defaults to "
          + DEFAULT_PAGE_SIZE + ".",
          schema = @Schema(minimum = "1", maximum = "500", defaultValue = "100"))
      @QueryParam(QP_LIMIT) Optional<Integer> limit,
      @Parameter(description = "How many messages to skip. Defaults to 0.",
          schema = @Schema(minimum = "0", defaultValue = "0"))
      @QueryParam(QP_OFFSET) Optional<Integer> offset) throws CedarException {
    CedarRequestContext c = buildRequestContext();
    c.must(c.user()).be(LoggedIn);

    PagedQuery page = new PagedQuery(DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE).limit(limit).offset(offset)
        .queryParameters(uriInfo.getQueryParameters());
    page.validate();

    PersistentUserMessageNotificationStatus notificationStatusEnum = null;
    if (notificationStatus.isPresent()) {
      notificationStatusEnum = PersistentUserMessageNotificationStatus.forValue(notificationStatus.get());
      if (notificationStatusEnum == null) {
        List<String> validStatuses = Arrays.stream(PersistentUserMessageNotificationStatus.values())
            .map(PersistentUserMessageNotificationStatus::getValue)
            .toList();
        return CedarResponse.badRequest().message("The " + QP_NOTIFICATION_STATUS + " value is invalid.")
            .parameter(QP_NOTIFICATION_STATUS, notificationStatus.get())
            .parameter("validNotificationStatus", validStatuses)
            .build();
      }
    }

    String currentUserId = c.requireCedarUser().getId();

    List<PersistentUserMessage> list = userMessageDAO.listForUser(currentUserId, notificationStatusEnum, null,
        page.getLimit(), page.getOffset());

    List<PersistentUserMessageExtract> messages = new ArrayList<>();

    for (PersistentUserMessage pum : list) {
      messages.add(buildUserMessageExtract(c, pum));
    }

    MessagePage response = new MessagePage(
        userMessageDAO.getTotalCountForUser(currentUserId),
        userMessageDAO.getUnreadCountForUser(currentUserId),
        userMessageDAO.getNotNotifiedCountForUser(currentUserId),
        messages,
        uriInfo.getRequestUri().toString(),
        userMessageDAO.countForUser(currentUserId, notificationStatusEnum, null),
        page.getLimit(), page.getOffset());

    return Response.ok().entity(response).build();
  }

  private PersistentUserMessageExtract buildUserMessageExtract(CedarRequestContext c, PersistentUserMessage pum) {
    return new PersistentUserMessageExtract(pum, senderScreenName(pum.getMessage().getSender()));
  }

  /**
   * The sender's display name, or null when there is none to be had: the sender is a process, or the
   * user server cannot answer for the id.
   * <p>
   * {@link UserSummaryCache#getUser} answers null for an id it could not resolve — a deleted account,
   * or the user server being unreachable — and that answer was dereferenced. Since a listing builds
   * one of these per message, a single unresolvable sender failed the whole of GET /messages with a
   * 500. A missing name degrades to no name, as the recipient lookup in postMessage already assumed
   * and as the resource server does for its provenance names.
   * <p>
   * Package-private so a test can ask it about a sender the cache has never held.
   */
  static @Nullable String senderScreenName(@Nullable PersistentMessageSender sender) {
    if (sender == null || sender.getSenderType() != PersistentMessageSenderType.USER) {
      return null;
    }
    CedarUserSummary userSummary = UserSummaryCache.getInstance().getUser(sender.getCid());
    return userSummary == null ? null : userSummary.getScreenName();
  }

  @GET
  @Timed
  @UnitOfWork
  @Path("/{id}")
  @Operation(summary = "Get one of the caller's messages",
      description = "Return one message belonging to the caller, together with its strong ETag for conditional PATCH updates.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "The message",
          content = @Content(schema = @Schema(ref = "#/components/schemas/Message")),
          headers = @Header(name = "ETag", ref = "#/components/headers/ETag")),
      @ApiResponse(responseCode = "401", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Unauthorized"),
      @ApiResponse(responseCode = "403", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "The message belongs to someone else"),
      @ApiResponse(responseCode = "404", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "No such message"),
      @ApiResponse(responseCode = "500", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Internal server error")
  })
  public Response getMessage(
      @Parameter(description = "Message identifier.", required = true)
      @PathParam(PP_ID) String id) throws CedarException {
    CedarRequestContext c = buildRequestContext();
    c.must(c.user()).be(LoggedIn);

    PersistentUserMessage pum = userMessageDAO.findByCid(id);
    if (pum == null) {
      return CedarResponse.notFound().message("User message not found by id")
          .parameter("id", id)
          .build();
    }
    if (!c.requireCedarUser().getId().equals(pum.getUser().getCid())) {
      return CedarResponse.forbidden().message("You do not have permission to read this user message")
          .build();
    }

    PersistentUserMessageExtract message = buildUserMessageExtract(c, pum);
    return Response.ok().entity(message).header(HttpHeaders.ETAG, etagOf(pum)).build();
  }

  @POST
  @Timed
  @UnitOfWork
  @Operation(summary = "Send a message",
      description = "Send a message to one user. The recipient is required and must be a user: "
          + "broadcast is not supported. The sender defaults to the caller; naming a sender means "
          + "sending on behalf of a process, which needs the process-message permission.")
  @RequestBody(description = "The message and its recipient", required = true,
      content = @Content(mediaType = MediaType.APPLICATION_JSON,
          schema = @Schema(ref = "#/components/schemas/MessageRequest")))
  @ApiResponses({
      @ApiResponse(responseCode = "201", description = "The message as stored",
          content = @Content(schema = @Schema(ref = "#/components/schemas/Message")),
          headers = {
              @Header(name = "Location", ref = "#/components/headers/Location"),
              @Header(name = "ETag", ref = "#/components/headers/ETag")
          }),
      @ApiResponse(responseCode = "400", content = @Content(schema = @Schema(implementation = CedarError.class)),
          description = "A null or invalid request, no recipient, an unsupported recipient type, or an unknown process sender"),
      @ApiResponse(responseCode = "401", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Unauthorized"),
      @ApiResponse(responseCode = "403", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Sending in a process's name without the permission to do so"),
      @ApiResponse(responseCode = "404", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "No such recipient"),
      @ApiResponse(responseCode = "415", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "The request Content-Type is not application/json"),
      @ApiResponse(responseCode = "500", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Internal server error")
  })
  @Consumes(MediaType.APPLICATION_JSON)
  public Response postMessage() throws CedarException {
    CedarRequestContext c = buildRequestContext();
    c.must(c.user()).be(LoggedIn);

    CedarUserSummary recipient = null;

    // A body the endpoint cannot read as the request it declares is the caller's to fix. Reading it
    // here reported an unknown or misspelled property as a 500, since the processing exception this
    // used to throw carries the server's own failure status.
    PersistentMessageRequest message = c.request().getRequestBody().convert(PersistentMessageRequest.class);
    if (message == null) {
      return CedarResponse.badRequest().message("The request body must be a JSON object").build();
    }

    PersistentMessageRecipient recipientInQuery = message.getRecipient();
    if (recipientInQuery == null) {
      return CedarResponse.badRequest().message("You need to specify a recipient").build();
    }

    PersistentMessageRecipientType recipientType = recipientInQuery.getRecipientType();
    if (recipientType == null) {
      return CedarResponse.badRequest().message("You need to specify a valid recipient type").build();
    }
    if (recipientType == PersistentMessageRecipientType.BROADCAST) {
      return CedarResponse.badRequest().message("Only the value 'user' is supported now as a recipient type")
          .build();
    }

    String recipientCid = recipientInQuery.getCid();
    recipient = UserSummaryCache.getInstance().getUser(recipientCid);
    if (recipient == null) {
      return CedarResponse.notFound().message("The specified recipient can not be found").build();
    }

    PersistentMessageRecipient persistentMessageRecipient =
        messageRecipientDAO.findOrCreateByCid(recipient.getId(), PersistentMessageRecipientType.USER);

    PersistentMessageSender persistentMessageSender = null;
    // Sender is not specified, it is the current user
    if (message.getSender() == null) {
      // The sender is the caller, so their id is already in hand. Asking the cache for it returned a
      // summary whose id is the id that was passed in, and dereferencing that answer failed the send
      // outright whenever the user server could not be reached — for a value the request already had.
      String senderCid = c.requireCedarUser().getId();
      persistentMessageSender = messageSenderDAO.findOrCreateByCid(senderCid, PersistentMessageSenderType.USER);
    } else {
      // Sender is specified, it must be a process
      PersistentMessageSender senderInQuery = message.getSender();
      if (senderInQuery.getSenderType() != PersistentMessageSenderType.PROCESS) {
        return CedarResponse.badRequest().message("If the sender is specified, the senderType must be 'process'")
            .build();
      } else {
        // It is a process
        PersistentMessageSenderProcessId processId = senderInQuery.getProcessId();
        if (processId == null || PersistentMessageSenderProcessId.NONE == processId) {
          return CedarResponse.badRequest().message("Unknown process id").build();
        }
        // The request must come from a user with permission
        CedarUser currentCedarUser = c.requireCedarUser();
        if (!currentCedarUser.has(CedarPermission.SEND_PROCESS_MESSAGE)) {
          return CedarResponse.forbidden().message("You do not have permission to send a message in the name of " +
              "a process").build();
        }
        persistentMessageSender = messageSenderDAO.findOrCreateByProcessId(processId,
            linkedDataUtil.buildNewLinkedDataId(CedarResourceType.PROCESS));
      }
    }

    PersistentUser persistentUser = userDAO.findOrCreateByCid(recipient.getId());

    String newMessageId = linkedDataUtil.buildNewLinkedDataId(CedarResourceType.MESSAGE);
    PersistentMessage persistentMessage = new PersistentMessage();
    persistentMessage.setSubject(message.getSubject());
    persistentMessage.setBody(message.getBody());
    persistentMessage.setCid(newMessageId);
    persistentMessage.setCreationDate(ZonedDateTime.now());
    persistentMessage.setExpirationDate(null);
    persistentMessage.setSender(persistentMessageSender);
    persistentMessage.setRecipient(persistentMessageRecipient);

    String newUserMessageId = linkedDataUtil.buildNewLinkedDataId(CedarResourceType.USERMESSAGE);
    PersistentUserMessage persistentUserMessage = new PersistentUserMessage();
    persistentUserMessage.setCid(newUserMessageId);
    persistentUserMessage.setMessage(persistentMessage);
    persistentUserMessage.setUser(persistentUser);
    persistentUserMessage.setReadStatus(PersistentUserMessageReadStatus.UNREAD);
    persistentUserMessage.setNotificationStatus(PersistentUserMessageNotificationStatus.NOTNOTIFIED);

    messageDAO.create(persistentMessage);
    userMessageDAO.create(persistentUserMessage);

    PersistentUserMessageExtract pume = buildUserMessageExtract(c, persistentUserMessage);
    URI location = uriInfo.getAbsolutePathBuilder().path(CedarUrlUtil.urlEncode(newUserMessageId)).build();
    return Response.created(location).entity(pume).header(HttpHeaders.ETAG, etagOf(persistentUserMessage)).build();
  }

  @PATCH
  @Timed
  @UnitOfWork
  @Path("/{id}")
  @Consumes(CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON)
  @Operation(summary = "Update a message's notification state",
      description = "Change the notification state of one of the caller's own messages, as a JSON "
          + "merge patch carrying `notificationStatus`. Nothing else about a message can be changed. "
          + "Requires the current ETag from GET /messages/{id} or POST /messages in If-Match.",
      parameters = @Parameter(ref = "#/components/parameters/IfMatch"))
  @RequestBody(description = "The new notification state", required = true,
      content = @Content(mediaType = CONTENT_TYPE_APPLICATION_MERGE_PATCH_JSON,
          schema = @Schema(ref = "#/components/schemas/MessageNotificationPatch")))
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "The message as updated",
          content = @Content(schema = @Schema(ref = "#/components/schemas/Message")),
          headers = @Header(name = "ETag", ref = "#/components/headers/ETag")),
      @ApiResponse(responseCode = "400", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "The notification status is missing or not one of the accepted values"),
      @ApiResponse(responseCode = "401", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Unauthorized"),
      @ApiResponse(responseCode = "403", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "The message belongs to someone else"),
      @ApiResponse(responseCode = "404", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "No such message"),
      @ApiResponse(responseCode = "412", ref = "#/components/responses/PreconditionFailed"),
      @ApiResponse(responseCode = "415", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "The request Content-Type is not application/merge-patch+json"),
      @ApiResponse(responseCode = "428", ref = "#/components/responses/PreconditionRequired"),
      @ApiResponse(responseCode = "500", content = @Content(schema = @Schema(implementation = CedarError.class)), description = "Internal server error")
  })
  public Response patchMessage(
      @Parameter(description = "Message identifier.", required = true)
      @PathParam(PP_ID) String id) throws CedarException {
    CedarRequestContext c = buildRequestContext();
    c.must(c.user()).be(LoggedIn);

    PersistentUserMessage pum = userMessageDAO.findByCid(id);
    if (pum == null) {
      return CedarResponse.notFound().message("User message not found by id")
          .parameter("id", id)
          .build();
    }

    if (!c.requireCedarUser().getId().equals(pum.getUser().getCid())) {
      // Forbidden, not unauthorized: the caller is identified and simply does not own this message.
      // A 401 tells them to authenticate again, which cannot help and hides the real answer.
      return CedarResponse.forbidden().message("You do not have permission to modify this user message")
          .build();
    }

    String ifMatch = c.getIfMatchHeader();
    if (ifMatch == null || RevisionPreconditionParser.isAbsent(ifMatch)) {
      return CedarResponse.preconditionRequired()
          .id(id)
          .errorKey(CedarErrorKey.ARTIFACT_PRECONDITION_REQUIRED)
          .message("Updating a message requires the current ETag in If-Match")
          .build();
    }
    long currentRevision = messageRevision(pum);
    RevisionPrecondition precondition = RevisionPreconditionParser.parse(ifMatch);
    if (!precondition.matches(currentRevision)) {
      return CedarResponse.status(CedarResponseStatus.PRECONDITION_FAILED)
          .id(id)
          .errorKey(CedarErrorKey.ARTIFACT_HAS_MOVED_ON)
          .message("The message has changed since it was read")
          .parameter("currentETag", RevisionPreconditionParser.format(currentRevision))
          .build();
    }

    CedarParameter notificationStatus = c.request().getRequestBody()
        .mustHaveOnly("notificationStatus")
        .get("notificationStatus");

    String notificationStatusV = null;
    // A parameter that is not empty has a value.
    String notificationStatusValue = notificationStatus.stringValue();
    if (!notificationStatus.isEmpty() && notificationStatusValue != null) {
      notificationStatusV = notificationStatusValue.trim();
    }

    PersistentUserMessageNotificationStatus ns = PersistentUserMessageNotificationStatus.forValue(notificationStatusV);
    if (ns == null) {
      return CedarResponse.badRequest().message("Invalid notificationStatus").build();
    }

    pum.setNotificationStatus(ns);

    pum = userMessageDAO.update(pum);

    PersistentUserMessageExtract message = buildUserMessageExtract(c, pum);
    return Response.ok().entity(message).header(HttpHeaders.ETAG, etagOf(pum)).build();
  }

  static long messageRevision(PersistentUserMessage pum) {
    long readBit = pum.getReadStatus() == PersistentUserMessageReadStatus.READ ? 2L : 0L;
    long notifiedBit = pum.getNotificationStatus() == PersistentUserMessageNotificationStatus.NOTIFIED ? 1L : 0L;
    return 1L + readBit + notifiedBit;
  }

  static String etagOf(PersistentUserMessage pum) {
    return RevisionPreconditionParser.format(messageRevision(pum));
  }

}

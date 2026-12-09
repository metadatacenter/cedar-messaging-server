package org.metadatacenter.messaging.model;

import org.jspecify.annotations.Nullable;
import com.fasterxml.jackson.annotation.JsonProperty;

public class PersistentMessageRequest {

  @JsonProperty("@id")
  private @Nullable String id;

  private @Nullable String subject;

  private @Nullable String body;

  @JsonProperty("to")
  private @Nullable PersistentMessageRecipient recipient;

  @JsonProperty("from")
  private @Nullable PersistentMessageSender sender;

  public @Nullable String getId() {
    return id;
  }

  public void setId(@Nullable String id) {
    this.id = id;
  }

  public @Nullable String getSubject() {
    return subject;
  }

  public void setSubject(@Nullable String subject) {
    this.subject = subject;
  }

  public @Nullable String getBody() {
    return body;
  }

  public void setBody(@Nullable String body) {
    this.body = body;
  }

  public @Nullable PersistentMessageRecipient getRecipient() {
    return recipient;
  }

  public void setRecipient(@Nullable PersistentMessageRecipient recipient) {
    this.recipient = recipient;
  }

  public @Nullable PersistentMessageSender getSender() {
    return sender;
  }

  public void setSender(@Nullable PersistentMessageSender sender) {
    this.sender = sender;
  }
}

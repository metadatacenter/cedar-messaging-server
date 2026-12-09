package org.metadatacenter.messaging.model;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

public class PersistentMessageSenderExtract {

  private String id;

  @Enumerated(EnumType.STRING)
  private PersistentMessageSenderType senderType;

  @Enumerated(EnumType.STRING)
  private PersistentMessageSenderProcessId processId;

  private @Nullable String screenName;

  public PersistentMessageSenderExtract(PersistentMessageSender sender, @Nullable String screenName) {
    this.id = sender.getCid();
    this.processId = sender.getProcessId();
    this.senderType = sender.getSenderType();
    this.screenName = screenName;
  }

  public String getId() {
    return id;
  }

  public PersistentMessageSenderType getSenderType() {
    return senderType;
  }

  public PersistentMessageSenderProcessId getProcessId() {
    return processId;
  }

  public @Nullable String getScreenName() {
    return screenName;
  }

}

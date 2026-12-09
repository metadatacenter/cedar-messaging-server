package org.metadatacenter.messaging.model;

import org.jspecify.annotations.Nullable;
import org.metadatacenter.constant.CedarConstants;

public class PersistentUserMessageExtract {

  private String id;
  private PersistentUserMessageReadStatus readStatus;
  private PersistentUserMessageNotificationStatus notificationStatus;
  private @Nullable String subject;
  private @Nullable String body;
  private String creationDate;
  private PersistentMessageSenderExtract from;

  public PersistentUserMessageExtract(PersistentUserMessage pum, @Nullable String screenName) {
    this.id = pum.getCid();
    this.readStatus = pum.getReadStatus();
    this.notificationStatus = pum.getNotificationStatus();

    this.subject = pum.getMessage().getSubject();
    this.body = pum.getMessage().getBody();
    this.creationDate = CedarConstants.xsdDateTimeFormatter.format(pum.getMessage().getCreationDate());

    this.from = new PersistentMessageSenderExtract(pum.getMessage().getSender(), screenName);
  }

  public String getId() {
    return id;
  }

  public void setId(String id) {
    this.id = id;
  }

  public PersistentUserMessageReadStatus getReadStatus() {
    return readStatus;
  }

  public void setReadStatus(PersistentUserMessageReadStatus readStatus) {
    this.readStatus = readStatus;
  }

  public PersistentUserMessageNotificationStatus getNotificationStatus() {
    return notificationStatus;
  }

  public void setNotificationStatus(PersistentUserMessageNotificationStatus notificationStatus) {
    this.notificationStatus = notificationStatus;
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

  public String getCreationDate() {
    return creationDate;
  }

  public void setCreationDate(String creationDate) {
    this.creationDate = creationDate;
  }

  public PersistentMessageSenderExtract getFrom() {
    return from;
  }

  public void setFrom(PersistentMessageSenderExtract from) {
    this.from = from;
  }
}

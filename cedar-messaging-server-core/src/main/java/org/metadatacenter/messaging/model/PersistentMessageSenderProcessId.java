package org.metadatacenter.messaging.model;

import org.jspecify.annotations.Nullable;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum PersistentMessageSenderProcessId {

  NONE(null),
  SUBMISSION_IMMPORT("submission.IMMPORT"),
  SUBMISSION_NCBI("submission.NCBI");

  private final @Nullable String value;

  PersistentMessageSenderProcessId(@Nullable String value) {
    this.value = value;
  }

  @JsonValue
  public @Nullable String getValue() {
    return value;
  }

  @JsonCreator
  public static @Nullable PersistentMessageSenderProcessId forValue(@Nullable String value) {
    if (value == null) {
      return NONE;
    }
    for (PersistentMessageSenderProcessId t : values()) {
      if (value.equals(t.getValue())) {
        return t;
      }
    }
    return null;
  }

}

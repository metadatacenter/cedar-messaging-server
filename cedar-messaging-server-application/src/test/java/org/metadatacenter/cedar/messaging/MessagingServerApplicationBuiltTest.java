package org.metadatacenter.cedar.messaging;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The application reads the services its initialization builds through a guard, so a step run out of order
 * fails with a message naming the step rather than a null dereference.
 */
class MessagingServerApplicationBuiltTest {

  @Test
  void aBuiltServiceIsReturned() {
    Object service = new Object();
    Assertions.assertSame(service, MessagingServerApplication.built(service, "message DAO", "initializeApp"));
  }

  @Test
  void aMissingServiceNamesTheStepThatBuildsIt() {
    IllegalStateException e = Assertions.assertThrows(IllegalStateException.class,
        () -> MessagingServerApplication.built(null, "message DAO", "initializeApp"));
    Assertions.assertEquals("The messaging server's message DAO is built in initializeApp, which runs first",
        e.getMessage());
  }
}

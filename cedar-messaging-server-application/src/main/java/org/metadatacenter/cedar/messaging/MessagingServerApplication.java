package org.metadatacenter.cedar.messaging;

import org.jspecify.annotations.Nullable;
import io.dropwizard.core.setup.Bootstrap;
import io.dropwizard.core.setup.Environment;
import org.metadatacenter.cedar.messaging.resources.CommandResource;
import org.metadatacenter.cedar.messaging.resources.MessagesResource;
import org.metadatacenter.cedar.messaging.resources.SummaryResource;
import org.metadatacenter.cedar.util.dw.CedarMicroserviceIndexResource;
import org.metadatacenter.cedar.util.dw.CedarHibernateBundle;
import org.metadatacenter.cedar.util.dw.CedarMicroserviceApplication;
import org.metadatacenter.config.CedarConfig;
import org.metadatacenter.messaging.dao.*;
import org.metadatacenter.messaging.model.*;
import org.metadatacenter.model.ServerName;
import org.metadatacenter.server.cache.user.UserSummaryCache;

public class MessagingServerApplication extends CedarMicroserviceApplication<MessagingServerConfiguration> {

  // Built in initializeWithBootstrap and initializeApp, which Dropwizard runs before runApp reads them.
  private @Nullable CedarHibernateBundle<MessagingServerConfiguration> hibernate;
  private @Nullable PersistentUserDAO userDAO;
  private @Nullable PersistentMessageDAO messageDAO;
  private @Nullable PersistentUserMessageDAO userMessageDAO;
  private @Nullable PersistentMessageSenderDAO messageSenderDAO;
  private @Nullable PersistentMessageRecipientDAO messageRecipientDAO;

  public static void main(String[] args) throws Exception {
    new MessagingServerApplication().run(args);
  }

  @Override
  protected ServerName getServerName() {
    return ServerName.MESSAGING;
  }

  @Override
  protected void initializeWithBootstrap(Bootstrap<MessagingServerConfiguration> bootstrap, CedarConfig cedarConfig) {
    hibernate = new CedarHibernateBundle<>(
        cedarConfig.getMessagingServerConfig(),
        PersistentMessage.class, new Class[]{
        PersistentUser.class,
        PersistentUserMessage.class,
        PersistentMessageRecipient.class,
        PersistentMessageSender.class
    }
    );
    bootstrap.addBundle(hibernate);
  }

  /** A service an earlier initialization step builds, or a failure naming the step that did not run. */
  private static <T> T built(@Nullable T service, String name, String step) {
    if (service == null) {
      throw new IllegalStateException("The messaging server's " + name + " is built in " + step
          + ", which runs first");
    }
    return service;
  }

  @Override
  public void initializeApp() {
    CedarHibernateBundle<MessagingServerConfiguration> hibernate =
        built(this.hibernate, "Hibernate bundle", "initializeWithBootstrap");

    UserSummaryCache.init(cedarConfig, userService);

    userDAO = new PersistentUserDAO(hibernate.getSessionFactory());
    messageDAO = new PersistentMessageDAO(hibernate.getSessionFactory());
    userMessageDAO = new PersistentUserMessageDAO(hibernate.getSessionFactory());
    messageSenderDAO = new PersistentMessageSenderDAO(hibernate.getSessionFactory());
    messageRecipientDAO = new PersistentMessageRecipientDAO(hibernate.getSessionFactory());
  }

  @Override
  public void runApp(MessagingServerConfiguration configuration, Environment environment) {
    String step = "initializeApp";
    PersistentUserDAO userDAO = built(this.userDAO, "user DAO", step);
    PersistentMessageDAO messageDAO = built(this.messageDAO, "message DAO", step);
    PersistentUserMessageDAO userMessageDAO = built(this.userMessageDAO, "user message DAO", step);
    PersistentMessageSenderDAO messageSenderDAO = built(this.messageSenderDAO, "message sender DAO", step);
    PersistentMessageRecipientDAO messageRecipientDAO = built(this.messageRecipientDAO, "message recipient DAO", step);

    final CedarMicroserviceIndexResource index =
        new CedarMicroserviceIndexResource(cedarConfig, getServerName());
    environment.jersey().register(index);

    final MessagesResource messages = new MessagesResource(cedarConfig, userDAO, messageDAO, userMessageDAO,
        messageSenderDAO, messageRecipientDAO);
    environment.jersey().register(messages);

    final SummaryResource summary = new SummaryResource(cedarConfig, userMessageDAO);
    environment.jersey().register(summary);

    final CommandResource command = new CommandResource(cedarConfig, userMessageDAO);
    environment.jersey().register(command);

  }
}

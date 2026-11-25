package com.bookloop.dao;

import com.bookloop.model.Administrator;
import com.bookloop.model.Book;
import com.bookloop.model.Exchange;
import com.bookloop.model.ListingFlag;
import com.bookloop.model.Meetup;
import com.bookloop.model.Member;
import com.bookloop.model.Message;
import com.bookloop.model.Notification;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.University;
import com.bookloop.model.User;
import com.bookloop.model.WishlistItem;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.SQLServerDialect;

public final class HibernateUtil {
    private HibernateUtil() {
    }

    public static SessionFactory buildSessionFactory() {
        return buildSessionFactory(System.getenv("BOOKLOOP_DB_URL"),
                System.getenv("BOOKLOOP_DB_USER"), System.getenv("BOOKLOOP_DB_PASSWORD"));
    }

    /** The application or command that creates the factory owns closing it. */
    public static SessionFactory buildSessionFactory(String jdbcUrl, String username, String password) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:sqlserver://")) {
            throw new IllegalArgumentException("Configure a SQL Server JDBC URL in BOOKLOOP_DB_URL");
        }

        StandardServiceRegistryBuilder builder = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.JAKARTA_JDBC_URL, jdbcUrl)
                .applySetting(AvailableSettings.JAKARTA_JDBC_DRIVER, "com.microsoft.sqlserver.jdbc.SQLServerDriver")
                .applySetting(AvailableSettings.DIALECT, SQLServerDialect.class.getName())
                .applySetting(AvailableSettings.HBM2DDL_AUTO, "validate")
                .applySetting(AvailableSettings.JDBC_TIME_ZONE, "UTC")
                .applySetting(AvailableSettings.JAVA_TIME_USE_DIRECT_JDBC, true)
                .applySetting(AvailableSettings.POOL_SIZE, 4);
        if (username != null && !username.isBlank()) {
            builder.applySetting(AvailableSettings.JAKARTA_JDBC_USER, username);
        }
        if (password != null) {
            builder.applySetting(AvailableSettings.JAKARTA_JDBC_PASSWORD, password);
        }

        StandardServiceRegistry registry = builder.build();
        try {
            return metadataSources(registry).buildMetadata().buildSessionFactory();
        } catch (RuntimeException | Error failure) {
            StandardServiceRegistryBuilder.destroy(registry);
            throw failure;
        }
    }

    static MetadataSources metadataSources(StandardServiceRegistry registry) {
        return new MetadataSources(registry)
                .addAnnotatedClass(User.class)
                .addAnnotatedClass(Member.class)
                .addAnnotatedClass(Administrator.class)
                .addAnnotatedClass(University.class)
                .addAnnotatedClass(Book.class)
                .addAnnotatedClass(WishlistItem.class)
                .addAnnotatedClass(Notification.class)
                .addAnnotatedClass(TradeProposal.class)
                .addAnnotatedClass(Exchange.class)
                .addAnnotatedClass(Message.class)
                .addAnnotatedClass(Meetup.class)
                .addAnnotatedClass(ListingFlag.class);
    }
}

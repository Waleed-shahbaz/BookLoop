package com.bookloop.dao;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import org.hibernate.SessionFactory;

final class SqlServerTestDatabase {
    private SqlServerTestDatabase() {
    }

    static SessionFactory open() throws SQLException {
        String url = System.getenv("BOOKLOOP_TEST_DB_URL");
        if (url == null || !url.startsWith("jdbc:sqlserver://")) {
            throw new IllegalStateException("Set BOOKLOOP_TEST_DB_URL for the isolated BookLoopTest database");
        }
        String user = System.getenv("BOOKLOOP_TEST_DB_USER");
        String password = System.getenv("BOOKLOOP_TEST_DB_PASSWORD");
        Properties credentials = new Properties();
        if (user != null && !user.isBlank()) {
            credentials.setProperty("user", user);
        }
        if (password != null) {
            credentials.setProperty("password", password);
        }
        try (Connection connection = DriverManager.getConnection(url, credentials);
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT DB_NAME()")) {
            if (!result.next() || !"BookLoopTest".equals(result.getString(1))) {
                throw new IllegalStateException("Integration tests must use the isolated BookLoopTest database");
            }
        }
        return HibernateUtil.buildSessionFactory(url, user, password);
    }
}

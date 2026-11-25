package com.bookloop.dao;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

class SqlServerAuthenticationIT extends AuthenticationScenarios {
    private static SessionFactory database;

    @BeforeAll
    static void openTestDatabase() throws Exception {
        database = SqlServerTestDatabase.open();
    }

    @AfterAll
    static void closeTestDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @Override
    protected SessionFactory factory() {
        return database;
    }
}

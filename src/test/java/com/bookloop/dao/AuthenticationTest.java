package com.bookloop.dao;

import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

class AuthenticationTest extends AuthenticationScenarios {
    private static SessionFactory database;

    @BeforeAll
    static void startTestDatabase() {
        var registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.JAKARTA_JDBC_URL, "jdbc:h2:mem:bookloop_auth;MODE=MSSQLServer")
                .applySetting(AvailableSettings.JAKARTA_JDBC_DRIVER, "org.h2.Driver")
                .applySetting(AvailableSettings.HBM2DDL_AUTO, "create-only")
                .applySetting("hibernate.hbm2ddl.create_namespaces", true)
                .applySetting("hibernate.hbm2ddl.halt_on_error", true)
                .build();
        try {
            database = HibernateUtil.metadataSources(registry).buildMetadata().buildSessionFactory();
        } catch (RuntimeException | Error failure) {
            StandardServiceRegistryBuilder.destroy(registry);
            throw failure;
        }
    }

    @AfterAll
    static void stopTestDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @Override
    protected SessionFactory factory() {
        return database;
    }
}

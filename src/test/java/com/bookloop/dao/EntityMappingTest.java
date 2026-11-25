package com.bookloop.dao;

import java.sql.Types;
import java.util.Set;
import java.util.TreeSet;

import com.bookloop.model.Administrator;
import com.bookloop.model.Book;
import com.bookloop.model.Exchange;
import com.bookloop.model.Member;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.User;
import com.bookloop.model.Wishlist;
import jakarta.persistence.JoinColumn;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityMappingTest {
    private static StandardServiceRegistry registry;
    private static Metadata metadata;

    @BeforeAll
    static void buildMetadataWithoutDatabase() {
        registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.DIALECT, SQLServerDialect.class.getName())
                .applySetting(AvailableSettings.ALLOW_METADATA_ON_BOOT, false)
                .build();
        metadata = HibernateUtil.metadataSources(registry).buildMetadata();
    }

    @AfterAll
    static void destroyRegistry() {
        StandardServiceRegistryBuilder.destroy(registry);
    }

    @Test
    void registeredClassesCoverExactlyElevenTablesAndUseSingleTableInheritance() {
        Set<String> tables = new TreeSet<>();
        metadata.getEntityBindings().forEach(entity -> tables.add(entity.getTable().getName()));
        metadata.getCollectionBindings().forEach(collection -> tables.add(collection.getCollectionTable().getName()));

        assertEquals(Set.of("UNIVERSITY", "USERS", "BOOK", "WISHLIST_ITEM", "NOTIFICATION", "TRADE_PROPOSAL",
                "PROPOSAL_BOOK", "EXCHANGE", "MESSAGE", "MEETUP", "LISTING_FLAG"), tables);
        assertSame(binding(User.class).getTable(), binding(Member.class).getTable());
        assertSame(binding(User.class).getTable(), binding(Administrator.class).getTable());
        assertEquals("MEMBER", binding(Member.class).getDiscriminatorValue());
        assertEquals("ADMIN", binding(Administrator.class).getDiscriminatorValue());
        assertEquals("role", binding(User.class).getDiscriminator().getColumns().get(0).getName());
        assertNull(metadata.getEntityBinding(Wishlist.class.getName()));
    }

    @ParameterizedTest
    @CsvSource({
            "Book,condition,book_condition", "Book,visibility,visibility", "Book,status,status",
            "TradeProposal,status,status", "Exchange,status,status", "Meetup,status,status", "ListingFlag,status,status"
    })
    void enumColumnsUseCharacterStorage(String entity, String property, String column) {
        PersistentClass mapping = metadata.getEntityBinding("com.bookloop.model." + entity);
        BasicValue value = (BasicValue) mapping.getProperty(property).getValue();
        assertEquals(column, value.getColumns().get(0).getName());
        assertTrue(value.getColumns().get(0).getSqlType(metadata).startsWith("varchar"));
    }

    @Test
    void relationshipColumnsAndHistoricalValuesHaveExpectedMappings() throws NoSuchFieldException {
        var offered = metadata.getCollectionBinding(TradeProposal.class.getName() + ".offeredBooks");
        assertEquals("PROPOSAL_BOOK", offered.getCollectionTable().getName());
        assertEquals("proposal_id", offered.getKey().getColumns().get(0).getName());
        assertEquals("book_id", offered.getElement().getColumns().get(0).getName());
        assertEquals(2, offered.getCollectionTable().getPrimaryKey().getColumns().size());

        assertEquals("owner_id", column(TradeProposal.class, "originalOwner").getName());
        assertFalse(TradeProposal.class.getDeclaredField("originalOwner").getAnnotation(JoinColumn.class).updatable());
        assertEquals("int", column(Exchange.class, "settlementAmount").getSqlType(metadata));
        assertEquals("nvarchar(max)", column(Exchange.class, "tradeSnapshot").getSqlType(metadata));
        assertEquals("nvarchar(150)", column(Book.class, "title").getSqlType(metadata));
        Column trust = column(Member.class, "trustRating");
        assertEquals(3, trust.getPrecision());
        assertEquals(2, trust.getScale());
        assertTrue(new SQLServerDialect().equivalentTypes(Types.DECIMAL, trust.getSqlTypeCode(metadata)));
    }

    private static PersistentClass binding(Class<?> type) {
        return metadata.getEntityBinding(type.getName());
    }

    private static Column column(Class<?> type, String property) {
        return binding(type).getProperty(property).getValue().getColumns().get(0);
    }
}

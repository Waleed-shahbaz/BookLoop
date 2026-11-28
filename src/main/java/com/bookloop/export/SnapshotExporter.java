package com.bookloop.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import com.bookloop.dao.ExchangeDAO;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.service.AuthService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.SessionFactory;

/** Writes a member's COMPLETED exchange history to a UTF-8 CSV with a BOM so Excel reads it correctly. */
public final class SnapshotExporter {
    private static final String HEADER = "exchange_id,completed_at_utc,your_role,seeker,original_owner,"
            + "requested_book,requested_points,offered_books,offered_points,settlement_points";

    private final SessionFactory factory;
    private final AuthService auth;
    private final ExchangeDAO exchanges = new ExchangeDAO();
    private final ObjectMapper json = new ObjectMapper();

    public SnapshotExporter(SessionFactory factory, AuthService auth) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
    }

    public void exportHistory(int memberId, Path destination) {
        Objects.requireNonNull(destination, "Destination is required");
        auth.requireMember(memberId);
        List<String> lines = factory.fromTransaction(session -> {
            List<String> rows = new ArrayList<>();
            rows.add(HEADER);
            for (Exchange e : exchanges.findByMember(session, memberId)) {
                if (e.getStatus() == ExchangeStatus.COMPLETED) {
                    rows.add(row(e, memberId));
                }
            }
            return rows;
        });
        try {
            Files.writeString(destination, "﻿" + String.join("\r\n", lines) + "\r\n", StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write the export file", failure);
        }
    }

    private String row(Exchange e, int memberId) {
        JsonNode s;
        try {
            s = json.readTree(e.getTradeSnapshot());
        } catch (JsonProcessingException bad) {
            throw new IllegalStateException("Exchange " + e.getExchangeId() + " has an unreadable snapshot", bad);
        }
        List<String> titles = new ArrayList<>();
        int offeredPoints = 0;
        for (JsonNode b : s.get("offeredBooks")) {
            titles.add(b.get("title").asText());
            offeredPoints += b.get("pointValue").asInt();
        }
        String role = s.get("seeker").get("userId").asInt() == memberId ? "seeker" : "original_owner";
        return List.of(
                String.valueOf(e.getExchangeId()),
                String.valueOf(e.getCompletedAt()),
                role,
                s.get("seeker").get("name").asText(),
                s.get("originalOwner").get("name").asText(),
                s.get("requestedBook").get("title").asText(),
                s.get("requestedBook").get("pointValue").asText(),
                String.join("; ", titles.stream().sorted().toList()),
                String.valueOf(offeredPoints),
                String.valueOf(e.getSettlementAmount()))
                .stream().map(SnapshotExporter::csv).collect(Collectors.joining(","));
    }

    private static String csv(String value) {
        return value.matches("(?s).*[\",\r\n].*") ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }
}

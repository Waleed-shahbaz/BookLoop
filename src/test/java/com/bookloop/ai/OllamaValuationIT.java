package com.bookloop.ai;

import com.bookloop.model.Condition;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaValuationIT {
    @Test
    void valuesThreeRealBooksAndConditions() {
        ValuationEngine engine = new ValuationEngine(new LocalLLMClient());
        value(engine, "Introduction to Algorithms", "Thomas H. Cormen et al.", "Computer Science", Condition.LIKE_NEW);
        value(engine, "Linear Algebra and Its Applications", "David C. Lay", "Mathematics", Condition.GOOD);
        value(engine, "Organic Chemistry", "Jonathan Clayden et al.", "Chemistry", Condition.FAIR);
    }

    private static void value(ValuationEngine engine, String title, String author, String category, Condition condition) {
        var book = ValuationEngineTest.book(title, condition);
        book.setAuthor(author);
        book.setCategory(category);
        long start = System.nanoTime();
        int points = engine.estimatePoints(book);
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue(points >= 1 && points <= 100);
        System.out.printf("Real Ollama: %s | %s | %d points | %d ms%n", title, condition, points, ms);
    }
}

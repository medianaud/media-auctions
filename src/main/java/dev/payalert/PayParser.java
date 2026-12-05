package dev.payalert;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STAND-IN parser. If you still have your original PayParser.java, use that one instead.
 * Recognises chat lines like:  Steve paid you $1.5M.   /   Steve paid you $1,250,000
 */
public final class PayParser {
    public record Payment(String player, String amount) {
    }

    private static final Pattern PAID = Pattern.compile(
            "^(?:\\[[^\\]]*\\]\\s*)?(\\w{3,16}) paid you \\$?([0-9][0-9,]*(?:\\.[0-9]+)?[KMBT]?)\\.?$",
            Pattern.CASE_INSENSITIVE);

    private PayParser() {
    }

    /** Returns the payment, or null if the chat line is not a payment. */
    public static Payment parse(String message) {
        if (message == null) return null;
        String clean = message.replaceAll("§.", "").trim();
        Matcher m = PAID.matcher(clean);
        if (!m.matches()) return null;
        return new Payment(m.group(1), m.group(2).replace(",", "").toUpperCase(Locale.ROOT));
    }
}

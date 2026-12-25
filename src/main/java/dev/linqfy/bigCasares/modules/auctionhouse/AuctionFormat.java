package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.modules.tideframe.PixelFont;
import dev.linqfy.bigCasares.modules.tideframe.ScreenArt;

import java.time.Duration;
import java.util.Locale;

/** Text helpers for prices and remaining time. */
public final class AuctionFormat {

    private AuctionFormat() {
    }

    public static String money(long amount) {
        return "$" + String.format(Locale.ROOT, "%,d", amount);
    }

    /** The amount written whole if it fits, otherwise short: never cut, which would read as another amount. */
    static String shortest(long amount, int width) {
        for (String candidate : java.util.List.of(money(amount), "$" + amount)) {
            if (PixelFont.get().width(candidate) <= width) return candidate;
        }
        return "$" + ScreenArt.amount(amount);
    }

    public static String remaining(Duration left) {
        if (left.isNegative() || left.isZero()) {
            return "expirada";
        }
        long days = left.toDays();
        long hours = left.toHoursPart();
        long minutes = left.toMinutesPart();
        if (days > 0) {
            return days + "d " + hours + "h";
        }
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        return Math.max(1, minutes) + "m";
    }

    /**
     * The item's own name when it has one, otherwise its id made readable ("Diamond sword"). Here rather than in the
     * panels, so the chat and action bar messages do not load the panel classes and their Paper dialogs.
     */
    public static String itemName(org.bukkit.inventory.ItemStack item) {
        org.bukkit.inventory.meta.ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String plain = org.bukkit.ChatColor.stripColor(meta.getDisplayName());
            if (plain != null && !plain.isBlank()) return plain.strip();
        }
        String id = item.getType().getKey().getKey().replace('_', ' ');
        return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    /** An enchantment level as the game writes it: I to X, then the number. */
    public static String roman(int level) {
        String[] numerals = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return level >= 1 && level <= 10 ? numerals[level] : Integer.toString(level);
    }

    /** The longest price a player can type in the publish dialog. */
    static final int PRICE_LENGTH = 16;

    /** A price typed in a dialog. The dialog's own limit is only the client's word, so its length is checked again. */
    static long typedPrice(String raw) {
        if (raw == null || raw.length() > PRICE_LENGTH) {
            throw new NumberFormatException("price is missing or too long");
        }
        return parsePrice(raw);
    }

    /** Parses a positive whole price such as {@code 1500}, {@code 1,500}, {@code 2k} or {@code 1.5m}. */
    public static long parsePrice(String raw) {
        String text = raw.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("_", "").replace("$", "");
        if (text.isEmpty()) {
            throw new NumberFormatException("empty price");
        }
        long multiplier = switch (text.charAt(text.length() - 1)) {
            case 'k' -> 1_000L;
            case 'm' -> 1_000_000L;
            case 'b' -> 1_000_000_000L;
            default -> 1L;
        };
        if (multiplier > 1) {
            text = text.substring(0, text.length() - 1);
        }
        java.math.BigDecimal value = new java.math.BigDecimal(text).multiply(java.math.BigDecimal.valueOf(multiplier));
        if (value.signum() <= 0 || value.stripTrailingZeros().scale() > 0) {
            throw new NumberFormatException("price must be a positive whole number");
        }
        return value.longValueExact();
    }
}

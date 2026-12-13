package dev.linqfy.bigCasares.modules.caichet;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Los Pantalones del Ojo que un jugador gano y todavia no recibio (sin Bukkit). La regla: <b>cada victoria es una
 * adjudicacion propia</b>, con su id, y se entregan todas, de a una, cuando hay lugar. Mismo esquema de recibos que
 * MutangoAwardClaim:
 * <ol>
 *   <li>si el jugador ya tiene el recibo de esa adjudicacion, ya se entrego (un corte dejo la lista sin limpiar): solo se
 *   saca de la lista;</li>
 *   <li>si no entra en el inventario, sigue pendiente y no se toca nada (no se tira al piso);</li>
 *   <li>se da el objeto, se anota el recibo, se saca de pendientes y se guarda al jugador;</li>
 *   <li>si algo falla a mitad, se deshace todo (objeto, recibo y lista) antes de relanzar el error.</li>
 * </ol>
 * La lista de pendientes, los recibos y el inventario viven en los datos del mismo jugador y se guardan juntos: un corte
 * antes de guardar deja la adjudicacion pendiente, y uno despues la deja con su recibo.
 */
final class EyePantsAwards {

    /** Los recibos que se recuerdan (los mas nuevos); sobra para cualquier cantidad de victorias seguidas. */
    static final int MAX_RECEIPTS = 32;

    enum Result { DELIVERED, ALREADY_DELIVERED, NO_ROOM }

    /** Lo que se guarda en el jugador. */
    interface Ledger {
        Set<UUID> pending();

        void setPending(Set<UUID> pending);

        Set<UUID> receipts();

        void setReceipts(Set<UUID> receipts);
    }

    /** El jugador que recibe. */
    interface Target {
        boolean hasRoom();

        /** Recuerda el inventario para poder deshacer. */
        void begin();

        void give();

        void persist();

        void rollback();
    }

    private EyePantsAwards() {
    }

    /** Anota una victoria (si ya estaba anotada o entregada, no cambia nada). */
    static void add(Ledger ledger, UUID award) {
        if (ledger.receipts().contains(award)) {
            return;
        }
        Set<UUID> pending = new LinkedHashSet<>(ledger.pending());
        if (pending.add(award)) {
            ledger.setPending(pending);
        }
    }

    /** Entrega una adjudicacion pendiente. */
    static Result claim(Ledger ledger, UUID award, Target target) {
        Set<UUID> pendingBefore = new LinkedHashSet<>(ledger.pending());
        Set<UUID> receiptsBefore = new LinkedHashSet<>(ledger.receipts());
        if (receiptsBefore.contains(award)) {
            Set<UUID> pending = new LinkedHashSet<>(pendingBefore);
            pending.remove(award);
            ledger.setPending(pending);
            return Result.ALREADY_DELIVERED;
        }
        if (!target.hasRoom()) {
            return Result.NO_ROOM;
        }
        target.begin();
        try {
            target.give();
            Set<UUID> receipts = new LinkedHashSet<>(receiptsBefore);
            receipts.add(award);
            ledger.setReceipts(trim(receipts, MAX_RECEIPTS));
            Set<UUID> pending = new LinkedHashSet<>(pendingBefore);
            pending.remove(award);
            ledger.setPending(pending);
            target.persist();
        } catch (RuntimeException failure) {
            ledger.setReceipts(receiptsBefore);
            ledger.setPending(pendingBefore);
            target.rollback();
            throw failure;
        }
        return Result.DELIVERED;
    }

    /** Entrega todas las que entren, en el orden en que se ganaron. Devuelve cuantas entrego. */
    static int claimAll(Ledger ledger, Target target) {
        int delivered = 0;
        for (UUID award : new LinkedHashSet<>(ledger.pending())) {
            Result result = claim(ledger, award, target);
            if (result == Result.NO_ROOM) {
                break;
            }
            if (result == Result.DELIVERED) {
                delivered++;
            }
        }
        return delivered;
    }

    /** Deja los max mas nuevos (la coleccion va del mas viejo al mas nuevo). */
    static Set<UUID> trim(Collection<UUID> receipts, int max) {
        Set<UUID> kept = new LinkedHashSet<>(receipts);
        int excess = kept.size() - max;
        var it = kept.iterator();
        while (excess-- > 0 && it.hasNext()) {
            it.next();
            it.remove();
        }
        return kept;
    }

    static String format(Set<UUID> ids) {
        return String.join(",", ids.stream().map(UUID::toString).toList());
    }

    static Set<UUID> parse(String raw) {
        Set<UUID> out = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String part : raw.split(",")) {
            try {
                out.add(UUID.fromString(part.strip()));
            } catch (IllegalArgumentException broken) {
                // un id roto no impide leer los demas
            }
        }
        return out;
    }
}

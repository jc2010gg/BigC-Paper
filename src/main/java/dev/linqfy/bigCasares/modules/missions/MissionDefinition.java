package dev.linqfy.bigCasares.modules.missions;

import java.util.Map;

public record MissionDefinition(
    String id,
    MissionScope scope,
    String title,
    String description,
    MissionType type,
    int goal,
    double reward,
    int weight,
    boolean enabled,
    Map<String, Object> params
) {
    /** A reward that is not a number (a typo such as {@code .nan} in the config) pays nothing instead of breaking the menus. */
    public MissionDefinition {
        if (!Double.isFinite(reward)) {
            java.util.logging.Logger.getLogger(MissionDefinition.class.getName())
                .warning("La recompensa de la misión " + id + " no es un número válido (" + reward + "); se usa 0.");
            reward = 0;
        }
    }
}

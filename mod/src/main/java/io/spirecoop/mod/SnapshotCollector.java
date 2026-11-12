package io.spirecoop.mod;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Copies selected fields only, on the game thread. Never calls game methods or RNG.
 * This is deliberately NOT a complete save state, a replay, or a canonical checksum input.
 */
final class SnapshotCollector {
    private final List<String> missing = new ArrayList<String>();

    static Map<String, Object> capture(List<String> loadedMods) {
        return new SnapshotCollector().collect(loadedMods);
    }

    private Map<String, Object> collect(List<String> loadedMods) {
        Map<String, Object> result = object();
        result.put("schemaVersion", 1);
        result.put("kind", "read-only-development-diagnostic");
        result.put("capturedAtUtc", Instant.now().toString());
        result.put("multiplayerImplemented", false);
        result.put("completeState", false);
        result.put("suitableForCanonicalChecksum", false);
        result.put("contentScope", "vanilla-only development target; not enforced");
        result.put("loadedMods", loadedMods == null ? loadedModIds() : new ArrayList<String>(loadedMods));
        result.put("limitations", Arrays.asList(
                "Selected fields only; internal card/relic/monster state may be omitted.",
                "Capture may occur mid-action and is not a deterministic synchronization boundary.",
                "Localized labels, object UUIDs and timestamps are diagnostic metadata.",
                "Missing or inaccessible requested fields are explicitly listed in missing."));

        Class<?> dungeon = type("com.megacrit.cardcrawl.dungeons.AbstractDungeon");
        Class<?> settings = type("com.megacrit.cardcrawl.core.Settings");
        result.put("settings", fields(settings, "Settings", "seed", "isDailyRun", "isTrial", "isEndless"));
        result.put("run", fields(dungeon, "AbstractDungeon", "id", "floorNum", "actNum",
                "ascensionLevel", "isAscensionMode", "screen"));
        Object player = read(dungeon, "player", "AbstractDungeon.player");
        result.put("player", player == null ? null : player(player));
        Object mapNode = read(dungeon, "currMapNode", "AbstractDungeon.currMapNode");
        Object room = mapNode == null ? null : read(mapNode, "room", "currMapNode.room");
        result.put("room", room == null ? null : room(room));
        Class<?> actionManager = type("com.megacrit.cardcrawl.actions.GameActionManager");
        result.put("turn", read(actionManager, "turn", "GameActionManager.turn"));

        Map<String, Object> rng = object();
        for (String name : Arrays.asList("monsterRng", "eventRng", "merchantRng", "cardRng",
                "treasureRng", "relicRng", "potionRng", "monsterHpRng", "aiRng",
                "shuffleRng", "cardRandomRng", "miscRng", "mapRng")) {
            Object random = read(dungeon, name, "AbstractDungeon." + name);
            rng.put(name, random == null ? null : fields(random, name, "counter"));
        }
        result.put("rngCounters", rng);
        result.put("missing", new ArrayList<String>(missing));
        return result;
    }

    private Map<String, Object> player(Object player) {
        Map<String, Object> data = creature(player, "player");
        data.putAll(fields(player, "player", "chosenClass", "gold", "masterMaxOrbs"));
        Class<?> panel = type("com.megacrit.cardcrawl.ui.panels.EnergyPanel");
        Map<String, Object> energy = object();
        energy.put("current", read(panel, "totalCount", "EnergyPanel.totalCount"));
        Object manager = read(player, "energy", "player.energy");
        energy.put("manager", manager == null ? null : fields(manager, "player.energy", "energyMaster"));
        data.put("energy", energy);
        Map<String, Object> piles = object();
        for (String name : Arrays.asList("hand", "drawPile", "discardPile", "exhaustPile", "masterDeck")) {
            Object pile = read(player, name, "player." + name);
            List<Object> cards = new ArrayList<Object>();
            if (pile != null) {
                for (Object card : elements(read(pile, "group", "player." + name + ".group"),
                        "player." + name + ".group")) {
                    cards.add(fields(card, "player." + name + "[]", "cardID", "uuid", "name", "type",
                            "cost", "costForTurn", "damage", "baseDamage", "block", "baseBlock",
                            "magicNumber", "baseMagicNumber", "upgraded", "timesUpgraded", "misc",
                            "freeToPlayOnce", "exhaust", "isEthereal", "retain", "selfRetain"));
                }
            }
            piles.put(name, pile == null ? null : cards);
        }
        data.put("cardPiles", piles);
        Object stance = read(player, "stance", "player.stance");
        data.put("stance", stance == null ? null : fields(stance, "player.stance", "ID"));
        data.put("relics", objectList(player, "relics", "player.relics", "relicId", "counter", "grayscale"));
        data.put("potions", objectList(player, "potions", "player.potions", "ID", "potency", "slot"));
        data.put("orbs", objectList(player, "orbs", "player.orbs", "ID", "passiveAmount", "evokeAmount"));
        return data;
    }

    private Map<String, Object> room(Object room) {
        Map<String, Object> data = fields(room, "room", "phase");
        Object group = read(room, "monsters", "room.monsters");
        List<Object> enemies = new ArrayList<Object>();
        if (group != null) {
            for (Object enemy : elements(read(group, "monsters", "room.monsters.monsters"),
                    "room.monsters.monsters")) {
                Map<String, Object> enemyData = creature(enemy, "enemy[]");
                enemyData.putAll(fields(enemy, "enemy[]", "id", "nextMove", "intent", "isEscaping"));
                enemies.add(enemyData);
            }
        }
        data.put("enemies", group == null ? null : enemies);
        return data;
    }

    private Map<String, Object> creature(Object creature, String context) {
        Map<String, Object> data = fields(creature, context, "name", "currentHealth", "maxHealth",
                "currentBlock", "isDead", "isDying");
        data.put("powers", objectList(creature, "powers", context + ".powers", "ID", "amount", "type"));
        return data;
    }

    private List<Object> objectList(Object owner, String field, String context, String... names) {
        List<Object> result = new ArrayList<Object>();
        for (Object element : elements(read(owner, field, context), context)) {
            result.add(fields(element, context + "[]", names));
        }
        return result;
    }

    private Map<String, Object> fields(Object owner, String context, String... names) {
        Map<String, Object> result = object();
        result.put("class", owner == null ? null : owner instanceof Class<?>
                ? ((Class<?>) owner).getName() : owner.getClass().getName());
        for (String name : names) {
            Object value = read(owner, name, context + "." + name);
            result.put(name, scalar(value));
        }
        return result;
    }

    private Object read(Object owner, String name, String context) {
        if (owner == null) {
            missing.add(context + ": owner unavailable");
            return null;
        }
        Class<?> current = owner instanceof Class<?> ? (Class<?>) owner : owner.getClass();
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                if (owner instanceof Class<?> && !Modifier.isStatic(field.getModifiers())) {
                    missing.add(context + ": expected static field");
                    return null;
                }
                return field.get(owner instanceof Class<?> ? null : owner);
            } catch (NoSuchFieldException exception) {
                current = current.getSuperclass();
            } catch (IllegalAccessException | RuntimeException exception) {
                missing.add(context + ": " + exception.getClass().getSimpleName());
                return null;
            }
        }
        missing.add(context + ": field not found");
        return null;
    }

    private Class<?> type(String name) {
        try {
            return Class.forName(name, false, SnapshotCollector.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError exception) {
            missing.add(name + ": class unavailable");
            return null;
        }
    }

    private List<Object> elements(Object value, String context) {
        List<Object> result = new ArrayList<Object>();
        if (value instanceof Iterable<?>) {
            for (Object element : (Iterable<?>) value) {
                result.add(element);
            }
        } else if (value != null && value.getClass().isArray()) {
            for (int index = 0; index < Array.getLength(value); index++) {
                result.add(Array.get(value, index));
            }
        } else if (value != null) {
            missing.add(context + ": collection format not recognized");
        }
        return result;
    }

    private static Object scalar(Object value) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Enum<?>) {
            return ((Enum<?>) value).name();
        }
        if (value instanceof java.util.UUID || value instanceof Character) {
            return value.toString();
        }
        return "[unserialized " + value.getClass().getName() + "]";
    }

    static List<String> loadedModIds() {
        SnapshotCollector reader = new SnapshotCollector();
        Class<?> loader = reader.type("com.evacipated.cardcrawl.modthespire.Loader");
        Object infos = reader.read(loader, "MODINFOS", "Loader.MODINFOS");
        List<String> result = new ArrayList<String>();
        for (Object info : reader.elements(infos, "Loader.MODINFOS")) {
            Object id = reader.read(info, "ID", "ModInfo.ID");
            result.add(id == null ? "[unknown mod ID]" : String.valueOf(scalar(id)));
        }
        for (String problem : reader.missing) {
            result.add("[unavailable: " + problem + "]");
        }
        return result;
    }

    private static Map<String, Object> object() {
        return new LinkedHashMap<String, Object>();
    }
}

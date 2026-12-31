package dev.zzzscan.core;

import java.util.*;

/** datamine.json + nap.json + the nanoka.cc name tables. */
public final class GameData {
    static final class ProtoField {
        String type;
        long xor;
        boolean hasXor, nested;
    }

    public static final class Named {
        public final String name;
        public final int rank;

        Named(String name, int rank) { this.name = name; this.rank = rank; }
    }

    public final Map<String, Object> datamine;
    public final Map<String, Long> seeds = new LinkedHashMap<>();
    final Map<Integer, Map<Integer, ProtoField>> byCmd = new HashMap<>();
    final Map<String, Map<Integer, ProtoField>> byName = new HashMap<>();
    public final Map<Integer, Named> characters = new HashMap<>();
    public final Map<Integer, Named> weapons = new HashMap<>();
    public final Map<Integer, String> sets = new HashMap<>();

    public GameData(String datamineJson, String napJson) {
        datamine = Json.obj(Json.parse(datamineJson));
        for (Map.Entry<String, Object> e : Json.obj(datamine.get("xorSeeds")).entrySet()) {
            seeds.put(e.getKey(), new java.math.BigInteger((String) e.getValue(), 16).longValue());
        }
        for (Object o : Json.arr(Json.parse(napJson))) {
            Map<String, Object> entry = Json.obj(o);
            Map<Integer, ProtoField> fields = new HashMap<>();
            for (Object fo : Json.arr(entry.get("fields"))) {
                Map<String, Object> f = Json.obj(fo);
                ProtoField p = new ProtoField();
                p.type = (String) f.get("type");
                p.nested = !Boolean.TRUE.equals(f.get("is_native_type")) && !Boolean.TRUE.equals(f.get("is_enum"));
                Object x = f.get("xor_value");
                if (x != null) {
                    p.hasXor = true;
                    p.xor = ((Number) x).longValue();
                }
                fields.put(Json.num(f, "number"), p);
            }
            byName.put((String) entry.get("name"), fields);
            if (entry.get("cmd_id") != null) byCmd.put(Json.num(entry, "cmd_id"), fields);
        }
    }

    public void loadNames(String charactersJson, String equipmentJson, String weaponsJson) {
        characters.clear();
        weapons.clear();
        sets.clear();
        named(charactersJson, characters);
        named(weaponsJson, weapons);
        for (Map.Entry<String, Object> e : Json.obj(Json.parse(equipmentJson)).entrySet()) {
            Object en = Json.obj(e.getValue()).get("en");
            if (en != null) sets.put(Integer.parseInt(e.getKey()), (String) Json.obj(en).get("name"));
        }
    }

    private static void named(String json, Map<Integer, Named> into) {
        for (Map.Entry<String, Object> e : Json.obj(Json.parse(json)).entrySet()) {
            Map<String, Object> v = Json.obj(e.getValue());
            Object name = v.get("en"), rank = v.get("rank");
            if (name != null) {
                into.put(Integer.parseInt(e.getKey()),
                        new Named((String) name, rank == null ? 0 : ((Number) rank).intValue()));
            }
        }
    }

    public int cmd(String name) { return Json.num(datamine, name); }

    public int field(String group, String name) { return Json.num(Json.obj(datamine.get(group)), name); }

    /** Undoes the per field XOR obfuscation (crypto/xorProtoFields.hpp). */
    void unxor(List<Proto.Field> message, Map<Integer, ProtoField> entry, int depth) {
        if (entry == null || depth > 32) return;
        for (Proto.Field f : message) {
            ProtoField p = entry.get(f.number);
            if (p == null) continue;
            if (p.nested) {
                if (f.wire != 2) continue;
                List<Proto.Field> nested = Proto.parse(f.bytes);
                if (nested == null) continue;
                unxor(nested, byName.get(p.type), depth + 1);
                f.bytes = Proto.write(nested);
            } else if (p.hasXor && (f.wire == 0 || f.wire == 1 || f.wire == 5)) {
                f.value ^= p.xor;
                if (f.wire == 5) f.value &= 0xFFFFFFFFL;
            }
        }
    }
}

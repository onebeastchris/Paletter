package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * One value as one wire leaf, both ways: {@link #encode} gives the NBT value, {@link #decode} the value back, null where
 * the leaf gives none (the codecs then report the field as not recoverable). The names follow DataFixerUpper:
 * {@code Codec.INT}, {@link #xmap}, {@link #comap}, plus {@link #table} for the value tables of {@code mappings.json} and
 * {@link #versioned} for a leaf whose shape changed between versions. Not API.
 *
 * @param <V> the API value
 */
public interface Codec<V> {
    /** @return the NBT value of the leaf, or null if the value has none (the codec reports it) */
    @Nullable Object encode(@NonNull V value);

    /** @return the value of an NBT leaf, or null if the leaf does not give one */
    @Nullable V decode(@NonNull Object nbt);

    /** @return the codec for these ops: itself, or what a {@link #resolved} codec gives for them */
    default @NonNull Codec<V> resolve(@NonNull Ops ops) {
        return this;
    }

    static <V> @NonNull Codec<V> of(@NonNull Function<V, Object> encode, @NonNull Function<Object, V> decode) {
        return new Codec<>() {
            @Override
            public Object encode(@NonNull V value) {
                return encode.apply(value);
            }

            @Override
            public V decode(@NonNull Object nbt) {
                return decode.apply(nbt);
            }
        };
    }

    /**
     * A codec that depends on the ops (the version, the experiments, the registry, the report): {@code resolve} gives the
     * codec {@code codec} makes for them.
     */
    static <V> @NonNull Codec<V> resolved(@NonNull Function<Ops, Codec<V>> codec) {
        return new Codec<>() {
            @Override
            public Object encode(@NonNull V value) {
                throw new IllegalStateException("resolve first");
            }

            @Override
            public V decode(@NonNull Object nbt) {
                throw new IllegalStateException("resolve first");
            }

            @Override
            public @NonNull Codec<V> resolve(@NonNull Ops ops) {
                return codec.apply(ops).resolve(ops);
            }
        };
    }

    /** {@code then} where {@code condition} holds, else {@code otherwise}: a leaf whose shape changed between versions. */
    static <V> @NonNull Codec<V> versioned(@NonNull Condition condition, @NonNull Codec<V> then, @NonNull Codec<V> otherwise) {
        return resolved(ops -> condition.test(ops) ? then : otherwise);
    }

    /** A boolean as a byte, 1 or 0. */
    Codec<Boolean> BOOL = of(Wire::bool, nbt -> nbt instanceof Number n ? n.byteValue() != 0 : null);
    Codec<String> STRING = of(v -> v, nbt -> nbt instanceof String s ? s : null);
    /** An int as a byte, short or int leaf. */
    Codec<Integer> BYTE = intAs("byte");
    Codec<Integer> SHORT = intAs("short");
    Codec<Integer> INT = intAs("int");
    /** A float as a float leaf. */
    Codec<Float> FLOAT = of(v -> number("float", v), n -> n instanceof Number x ? x.floatValue() : null);
    /** A vector as a list of three floats. */
    Codec<Vector3f> VEC3 = of(v -> Wire.floats(List.of(v.getX(), v.getY(), v.getZ())),
        nbt -> nbt instanceof List<?> l && l.size() == 3 && l.stream().allMatch(Float.class::isInstance)
            ? Vector3f.from((Float) l.get(0), (Float) l.get(1), (Float) l.get(2)) : null);
    /** Lists of scalars as list leaves (an empty list has no element type, as BDS sends it). */
    Codec<List<String>> STRINGS = listOf(Wire::strings, String.class);
    Codec<List<Integer>> INTS = listOf(Wire::ints, Integer.class);

    private static <E> Codec<List<E>> listOf(Function<List<E>, Object> encode, Class<E> type) {
        return of(encode, nbt -> nbt instanceof List<?> l && l.stream().allMatch(type::isInstance) ? l.stream().map(type::cast).toList() : null);
    }

    private static Codec<Integer> intAs(String nbt) {
        return of(v -> number(nbt, v), n -> n instanceof Number x ? x.intValue() : null);
    }

    private static Object number(String nbt, Number value) {
        double v = value.doubleValue();
        return switch (nbt) {
            case "byte" -> Wire.toByte(v);
            case "short" -> Wire.toShort(v);
            case "int" -> Wire.toInt(v);
            case "long" -> (long) v;
            case "float" -> Wire.toFloat(v);
            case "double" -> v;
            default -> throw new IllegalArgumentException("a number as " + nbt);
        };
    }

    /** This codec on another value type: an API enum as its add-on string ({@code Slot::of}, {@code Slot::value}). */
    default <W> @NonNull Codec<W> xmap(@NonNull Function<V, W> to, @NonNull Function<W, V> from) {
        Codec<V> codec = this;
        return of(w -> codec.encode(from.apply(w)), nbt -> {
            V v = codec.decode(nbt);
            return v == null ? null : to.apply(v);
        });
    }

    /** This codec on another value type, encode only (DataFixerUpper's {@code Encoder.comap}): an external enum's name. */
    default <W> @NonNull Codec<W> comap(@NonNull Function<W, V> from) {
        Codec<V> codec = this;
        return of(w -> codec.encode(from.apply(w)), nbt -> null);
    }

    /** {@link #xmap} of each element, for a codec of a list: a list of API enums as their add-on strings. */
    @SuppressWarnings("unchecked")
    default <E, W> @NonNull Codec<List<W>> xmapEach(@NonNull Function<E, W> to, @NonNull Function<W, E> from) {
        return ((Codec<List<E>>) this).xmap(l -> l.stream().map(to).toList(), l -> l.stream().map(from).toList());
    }

    /**
     * A value table ({@code enum-table} and {@code table} rules of {@code mappings.json}): the leaf of each key (the value's
     * add-on string; {@link #xmap} or {@link #comap} from the API value). It decodes only where no two keys share a leaf;
     * the generator gives a table that is not one-to-one as an encode-only leaf.
     */
    static @NonNull Codec<String> table(@NonNull Map<String, Object> table) {
        Map<Object, String> back = new HashMap<>();
        table.forEach((k, v) -> back.put(v, k));
        return of(table::get, back::get);
    }

    /**
     * {@link #table} with the leaf of every key it does not list (an open enum's undocumented values, {@code table} rules
     * with a fallback).
     */
    static @NonNull Codec<String> table(@NonNull Map<String, Object> table, @NonNull Object fallback) {
        Codec<String> listed = table(table);
        return of(k -> table.getOrDefault(k, fallback), listed::decode);
    }

    /** A string between a fixed prefix and suffix, namespaced ({@code affix} rules: {@code minecraft:pig<>}). */
    static @NonNull Codec<String> affix(@NonNull String prefix, @NonNull String suffix) {
        return of(v -> prefix + Wire.namespaced(v) + suffix, nbt -> nbt instanceof String s && s.length() >= prefix.length() + suffix.length()
            && s.startsWith(prefix) && s.endsWith(suffix) ? s.substring(prefix.length(), s.length() - suffix.length()) : null);
    }

    /**
     * Strings as a list in BDS's order ({@code ordered-set} rules): {@code order}'s values that the list has, or without an
     * order the list's own without duplicates. A value outside the order is left out (the codec's check reports it).
     */
    static @NonNull Codec<List<String>> orderedSet(@Nullable List<String> order) {
        return of(v -> Wire.strings(order == null ? v.stream().distinct().toList() : order.stream().filter(v::contains).toList()),
            STRINGS::decode);
    }

    /**
     * Strings as the bits each sets in a number leaf ({@code bitset} rules). Decoding gives the values whose bits are all set,
     * ordered by their bits (then by name), if they set exactly the leaf's bits; else no value. The order is fixed: the
     * table's own ({@code Map.ofEntries}) differs from one run to the next.
     */
    static @NonNull Codec<List<String>> bits(@NonNull String nbt, @NonNull Map<String, Long> bits) {
        List<Map.Entry<String, Long>> ordered = bits.entrySet().stream()
            .sorted(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey())).toList();
        return of(v -> number(nbt, v.stream().mapToLong(x -> bits.getOrDefault(x, 0L)).reduce(0, (a, x) -> a | x)), n -> {
            if (!(n instanceof Number number)) {
                return null;
            }
            long value = number.longValue() & (nbt.equals("byte") ? 0xFF : nbt.equals("short") ? 0xFFFF : 0xFFFFFFFFL);
            List<String> values = ordered.stream().filter(e -> e.getValue() != 0 && (value & e.getValue()) == e.getValue())
                .map(Map.Entry::getKey).toList();
            long set = values.stream().mapToLong(bits::get).reduce(0, (a, x) -> a | x);
            return set == value ? values : null;
        });
    }

    /** A number as a number leaf through a line ({@code linear} rules): {@code linear("int").divide(90).wrap(4)}. */
    static @NonNull Linear linear(@NonNull String nbt) {
        return new Linear(nbt, 1, 0, 0, 0, false);
    }

    /**
     * {@code leaf = value * scale + offset} ({@code value / divisor + offset} for a scale of one over a whole number, which
     * an integral leaf would otherwise truncate short of), wrapped into {@code [0, modulo)} if one is given, in float
     * arithmetic for {@link #float32()} (the value, the scale and the offset as floats, as BDS computes {@code use_duration}).
     * An integral leaf truncates the result. Encode only. The parameters are those of the rule in {@code mappings.json}.
     */
    record Linear(@NonNull String nbt, double scale, double divisor, double offset, long modulo, boolean inFloats) implements Codec<Number> {
        public @NonNull Linear times(double scale) {
            return new Linear(nbt, scale, 0, offset, modulo, inFloats);
        }

        public @NonNull Linear divide(double divisor) {
            return new Linear(nbt, 1, divisor, offset, modulo, inFloats);
        }

        public @NonNull Linear plus(double offset) {
            return new Linear(nbt, scale, divisor, offset, modulo, inFloats);
        }

        public @NonNull Linear wrap(long modulo) {
            return new Linear(nbt, scale, divisor, offset, modulo, inFloats);
        }

        public @NonNull Linear float32() {
            return new Linear(nbt, scale, divisor, offset, modulo, true);
        }

        @Override
        public Object encode(@NonNull Number value) {
            double x = value.doubleValue();
            double line = inFloats ? (double) ((float) x * (float) scale + (float) offset) : divisor != 0 ? x / divisor + offset : scale * x + offset;
            return number(nbt, modulo != 0 ? Math.floorMod(Math.round(line), modulo) : line);
        }

        @Override
        public Number decode(@NonNull Object nbt) {
            return null;
        }
    }

    /** Strings as a list of compounds holding each under one key ({@code [{name: "minecraft:dirt"}]}). */
    static @NonNull Codec<List<String>> keyed(@NonNull String key) {
        return of(values -> values.isEmpty() ? Wire.emptyList()
                : new org.cloudburstmc.nbt.NbtList<>(org.cloudburstmc.nbt.NbtType.COMPOUND,
                    values.stream().map(v -> org.cloudburstmc.nbt.NbtMap.builder().putString(key, v).build()).toList()),
            nbt -> nbt instanceof List<?> l && l.stream().allMatch(e -> e instanceof org.cloudburstmc.nbt.NbtMap m && m.get(key) instanceof String)
                ? l.stream().map(e -> ((org.cloudburstmc.nbt.NbtMap) e).getString(key)).toList() : null);
    }

    /**
     * A block descriptor's states as item components send them ({@link Wire#states}: every value an int, a string as 0 with a
     * report); decoding gives the ints.
     */
    Codec<Map<String, Object>> BLOCK_STATES = resolved(ops -> of(states -> Wire.states(ops.ctx(), states),
        nbt -> nbt instanceof org.cloudburstmc.nbt.NbtMap m ? new java.util.LinkedHashMap<>(m) : null));

    /**
     * This codec with the leaf BDS sends where the value is not set ({@code whenAbsent}): the encoder writes {@code nbt}
     * where the field is null or an enclosing object is ({@link #REMOVE} leaves the leaf out).
     */
    default @NonNull Codec<V> unset(@NonNull Object nbt) {
        return new Unset<>(this, nbt);
    }

    /** A codec and its leaf where the value is not set ({@link #unset}). */
    record Unset<V>(@NonNull Codec<V> codec, @NonNull Object nbt) implements Codec<V> {
        @Override
        public @Nullable Object encode(@NonNull V value) {
            return codec.encode(value);
        }

        @Override
        public @Nullable V decode(@NonNull Object leaf) {
            return codec.decode(leaf);
        }

        @Override
        public @NonNull Codec<V> resolve(@NonNull Ops ops) {
            return codec.resolve(ops);
        }
    }

    /**
     * This codec of a number for a version whose range is narrower than the one the builders check (the widest any bundled
     * version takes): a value outside {@code [min, max]} (null: no bound) is sent as the bound it passes, with a report.
     * Decoding is this codec's. Wrap it in {@link #unset}, not the other way round: the encoder looks for the {@link Unset}.
     *
     * @param field the add-on JSON key, for the report
     */
    @SuppressWarnings("unchecked")
    default @NonNull Codec<V> clamped(@NonNull String field, @Nullable Double min, @Nullable Double max) {
        Codec<V> codec = this;
        return resolved(ops -> {
            Codec<V> resolved = codec.resolve(ops);
            return of(v -> {
                double x = ((Number) v).doubleValue();
                V sent = (V) like((Number) v, min != null && x < min ? min : max != null && x > max ? max : x);
                // compared in the value's own type: 0.1f is above 0.1 as a double, not as a float
                if (!sent.equals(v)) {
                    ops.changed(field + " " + v + " is sent as " + sent + ": the range is [" + Check.format(min, "-inf") + ", "
                        + Check.format(max, "inf") + "]");
                }
                return resolved.encode(sent);
            }, resolved::decode);
        });
    }

    /** {@code value} as a number of the type of {@code like}, which the codec it goes to takes. */
    private static Number like(Number like, double value) {
        return switch (like) {
            case Float x -> (float) value;
            case Double x -> value;
            case Long x -> (long) value;
            case Integer x -> (int) value;
            case Short x -> (short) value;
            case Byte x -> (byte) value;
            default -> throw new IllegalArgumentException("a number of " + like.getClass());
        };
    }

    /** What a codec encodes to remove its leaf ({@code <not sent>} in a table of {@code mappings.json}). */
    Object REMOVE = new Object() {
        @Override
        public String toString() {
            return "<not sent>";
        }
    };

    /** The same leaf for every value: a constant the field's presence switches on. Encode only. */
    static <V> @NonNull Codec<V> constant(@NonNull Object nbt) {
        return of(v -> nbt, n -> null);
    }
}

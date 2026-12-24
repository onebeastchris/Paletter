package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** The encoding {@link Ops}: puts each leaf of a component into its node. Not API. */
public final class EncoderOps implements Ops {
    private final WireContext ctx;
    private final WireNode out;
    /** The component, for reports and for the leaves it owns ({@link ComponentIndex#OWNERS}). */
    private final String component;
    /** The owner of each leaf several components write: the component's own node has them, an element's has none. */
    private final Map<String, String> owners;

    public EncoderOps(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull String component) {
        this(ctx, out, component, ComponentIndex.OWNERS);
    }

    private EncoderOps(WireContext ctx, WireNode out, String component, Map<String, String> owners) {
        this.ctx = ctx;
        this.out = out;
        this.component = component;
        this.owners = owners;
    }

    @Override
    public @NonNull WireContext ctx() {
        return ctx;
    }

    @Override
    public boolean decoding() {
        return false;
    }

    @Override
    public <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                             @NonNull Consumer<? super V> set) {
        field(path, codec, c, get);
    }

    @Override
    public <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get) {
        V value = c == null ? null : get.apply(c);
        if (value != null) {
            // a value without a leaf keeps the leaf's default; Ops#unknown reports it
            put(path, codec.resolve(this).encode(value));
        } else if (codec instanceof Codec.Unset<V> unset) {
            // the field, or an object it is in, is not set
            put(path, unset.nbt());
        }
    }

    /**
     * Puts a leaf: nothing for null, removes it for {@link Codec#REMOVE}; a leaf several components write keeps its owner's
     * value whatever the order of the components ({@link WireNode#own}).
     */
    private void put(String path, @Nullable Object nbt) {
        if (nbt == null) {
            return;
        }
        if (nbt == Codec.REMOVE) {
            out.remove(path);
            return;
        }
        String owner = owners.get(path);
        if (owner == null) {
            out.put(path, nbt);
        } else if (owner.equals(component)) {
            out.own(path, nbt);
        } else {
            out.putUnowned(path, nbt);
        }
    }

    @Override
    public void notDecoded(@NonNull String what) {
    }

    @Override
    public <T, X> void object(@Nullable T c, @NonNull Function<T, X> get, @NonNull Consumer<? super X> set, @NonNull BiFunction<Ops, X, X> body) {
        body.apply(this, c == null ? null : get.apply(c));
    }

    @Override
    public void constant(@NonNull String path, @NonNull Object nbt) {
        put(path, nbt);
    }

    @Override
    public <T, E> void list(@NonNull String path, @Nullable T c, @NonNull Function<T, List<E>> get, @NonNull Consumer<List<E>> set,
                            @NonNull BiFunction<Ops, E, E> element) {
        List<E> list = c == null ? null : get.apply(c);
        if (list == null) {
            return;
        }
        out.list(path);
        for (E e : list) {
            element.apply(new EncoderOps(ctx, out.element(path), component, Map.of()), e);
        }
    }

    @Override
    public void drop(@NonNull String message) {
        ctx.drop(component, message);
    }

    @Override
    public void changed(@NonNull String message) {
        ctx.changed(component, message);
    }

    @Override
    public <T> void unknown(@NonNull String field, @Nullable T c, @NonNull Function<T, ?> key, @NonNull Set<String> known,
                            @NonNull List<String> sent, @NonNull List<String> unset) {
        Object value = c == null ? null : key.apply(c);
        // a list's values each
        Collection<?> values = value instanceof Collection<?> list ? list : value == null ? List.of() : List.of(value);
        for (Object each : values) {
            if (known.contains(String.valueOf(each))) {
                continue;
            }
            if (sent.isEmpty()) {
                ctx.drop(component, field + " = " + each + " has no known wire value");
            } else {
                boolean one = unset.size() == 1;
                ctx.changed(component, field + " = " + each + " is sent as " + String.join(", ", sent) + ", but " + String.join(", ", unset)
                    + (one ? " has" : " have") + " no known wire value for it and keep" + (one ? "s its" : " their") + " default");
            }
        }
    }

    @Override
    public <T> T build(@Nullable T c, @NonNull Supplier<T> build) {
        return c;
    }
}

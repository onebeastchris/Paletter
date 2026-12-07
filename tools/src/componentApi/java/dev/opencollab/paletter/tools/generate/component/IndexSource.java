package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes {@code ComponentIndex}: every generated component type by add-on JSON name, the JSON keys, value forms and
 * descriptor fields of every generated class, and the protocol constants of the spec captures.
 */
final class IndexSource {
    private IndexSource() {
    }

    /**
     * {@code molangVersion(minEngineVersion)}: the {@code molangVersion} of {@code molangVersions} in {@code mappings.json} for a
     * pack's {@code min_engine_version}, the newest entry at or below it (the oldest below all); null is the newest.
     */
    private static MethodSpec molangVersion(ApiModel model) {
        List<Map.Entry<String, com.google.gson.JsonElement>> entries = new ArrayList<>(model.molangVersions.entrySet());
        CodeBlock.Builder body = CodeBlock.builder();
        body.beginControlFlow("if (minEngineVersion == null)").addStatement("return $L", entries.getLast().getValue().getAsInt()).endControlFlow();
        for (int i = entries.size() - 1; i > 0; i--) {
            body.beginControlFlow("if ($T.compareVersions(minEngineVersion, $S) >= 0)", WireSource.WIRE, entries.get(i).getKey())
                .addStatement("return $L", entries.get(i).getValue().getAsInt()).endControlFlow();
        }
        body.addStatement("return $L", entries.getFirst().getValue().getAsInt());
        return MethodSpec.methodBuilder("molangVersion").addModifiers(Modifier.PUBLIC, Modifier.STATIC).returns(int.class)
            .addJavadoc("The {@code molangVersion} BDS writes into every block of a pack of this {@code min_engine_version}"
                + " ({@code molangVersions} of\n{@code data/model/mappings.json}: " + model.molangVersions + ", each from that engine version on;"
                + " the oldest\nalso below it, unverified).\n\n@param minEngineVersion the pack's engine version, e.g. {@code 1.19.40}; null for"
                + " the newest\n@return the molangVersion\n")
            .addParameter(ParameterSpec.builder(String.class, "minEngineVersion").addAnnotation(ClassName.get("org.checkerframework.checker.nullness.qual", "Nullable")).build())
            .addCode(body.build()).build();
    }

    static TypeSpec index(ApiModel model, Map<String, String> owners) {
        TypeName classMap = ParameterizedTypeName.get(ApiSource.MAP, ApiSource.STRING,
            ParameterizedTypeName.get(ClassName.get(Class.class), com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class)));
        TypeName keyMap = ParameterizedTypeName.get(ApiSource.MAP,
            ParameterizedTypeName.get(ClassName.get(Class.class), com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class)),
            ParameterizedTypeName.get(ApiSource.MAP, ApiSource.STRING, ApiSource.STRING));
        ClassName linked = ClassName.get(LinkedHashMap.class);
        TypeSpec.Builder type = TypeSpec.classBuilder("ComponentIndex").addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Every generated component type by add-on JSON name, and the JSON key of every field of every generated class\n"
                + "(class -> JSON key -> accessor, in the order of the builder's fields). For tests and tooling; not API.\n");
        for (String name : List.of("ITEM", "BLOCK", "TRAIT", "STANDALONE")) {
            type.addField(FieldSpec.builder(classMap, name, Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL).initializer("new $T<>()", linked).build());
        }
        type.addField(FieldSpec.builder(keyMap, "JSON_KEYS", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL).initializer("new $T<>()", linked).build());
        type.addField(FieldSpec.builder(keyMap, "FORMS", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("Synthetic fields of value forms: class -> JSON type (boolean, string, ...) -> accessor. An accessor\n"
                + "ending in {@code []} is the list field the value form is one entry of (the object form of a list).\n")
            .initializer("new $T<>()", linked).build());
        type.addField(FieldSpec.builder(keyMap, "DESCRIPTORS", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The item and block descriptor fields (api.json {@code descriptors}) that are a name: record class -> record component ->\n"
                + "{@code item} or {@code block}. Add-on JSON writes a descriptor as a name or as an object with {@code name}.\n")
            .initializer("new $T<>()", linked).build());
        type.addField(FieldSpec.builder(ParameterizedTypeName.get(ApiSource.MAP,
                ParameterizedTypeName.get(ClassName.get(Class.class), com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class)),
                ParameterizedTypeName.get(ApiSource.MAP, ClassName.get(Integer.class), ApiSource.STRING)), "GATED",
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The components a captured BDS took only with an experiment toggle (an experiment run of the spec\n"
                + "capture): class -> first protocol of the capture window -> toggle id. A palette of such a window reports the\n"
                + "component when it does not enable the toggle.\n")
            .initializer("new $T<>()", linked).build());
        type.addField(FieldSpec.builder(ParameterizedTypeName.get(ApiSource.MAP, ClassName.get(Integer.class),
                ParameterizedTypeName.get(ClassName.get(java.util.Set.class), ApiSource.STRING)), "EXPERIMENT_OVERLAYS",
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The experiment toggles whose overlays ({@code experiments} of {@code data/model/mappings.json}) change what the\n"
                + "encoders write: first protocol of a capture window -> toggle ids. A palette that requests such a toggle enables it, though\n"
                + "no vanilla content needs it.\n")
            .initializer("$L", overlays(model)).build());
        type.addField(FieldSpec.builder(ParameterizedTypeName.get(ApiSource.MAP, ApiSource.STRING, ApiSource.STRING), "OWNERS",
                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The leaves several components write (the generator's {@code SharedLeaves}): leaf -> the component that owns it,\n"
                + "whose value the leaf keeps whatever the order of the components ({@code EncoderOps}, {@code WireNode.own}).\n")
            .initializer("$T.ofEntries($L)", Map.class, CodeBlock.join(owners.entrySet().stream()
                .map(e -> CodeBlock.of("$T.entry($S, $S)", Map.class, e.getKey(), e.getValue())).toList(), ", ")).build());
        CodeBlock.Builder init = CodeBlock.builder();
        for (Comp c : model.components) {
            String map = c.standalone ? "STANDALONE" : c.kind.name();
            ClassName cls = ApiSource.className(c);
            init.addStatement("$N.put($S, $T.class)", map, c.standalone ? c.id : c.name, cls);
            keys(init, cls, c.root);
            for (ObjType o : c.types.values()) {
                keys(init, cls.nestedClass(o.name), o);
            }
            List<CodeBlock> forms = new ArrayList<>();
            for (Field f : c.root.fields) {
                if (f.form != null) {
                    forms.add(CodeBlock.of("$S, $S", f.form, f.java));
                }
            }
            c.elementForms.forEach((form, list) -> forms.add(CodeBlock.of("$S, $S", form, list + "[]")));
            if (!forms.isEmpty()) {
                init.addStatement("FORMS.put($T.class, $L)", cls, mapOf(forms));
            }
            // A window BDS sends the component in only with a toggle on (its experiment run)
            Map<Integer, String> gatedBy = new java.util.TreeMap<>();
            for (ApiModel.Window w : c.wireWindows) {
                if (w.gatedBy() != null) {
                    w.mapping().getAsJsonArray("protocols").forEach(p -> gatedBy.put(p.getAsInt(), w.gatedBy()));
                }
            }
            List<CodeBlock> gated = new ArrayList<>();
            gatedBy.forEach((window, toggle) -> gated.add(CodeBlock.of("$L, $S", window, toggle)));
            if (!gated.isEmpty()) {
                init.addStatement("GATED.put($T.class, $L)", cls, mapOf(gated));
            }
            descriptors(init, cls, c.root);
            for (ObjType o : c.types.values()) {
                descriptors(init, cls.nestedClass(o.name), o);
            }
        }
        type.addStaticBlock(init.build());
        type.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        if (!model.molangVersions.isEmpty()) {
            type.addMethod(molangVersion(model));
        }
        type.addField(FieldSpec.builder(int.class, "OLDEST_CAPTURED_PROTOCOL", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The oldest protocol a spec capture of BDS exists for: the shapes in {@code data/model/mappings.json} were observed from here.\n")
            .initializer("$L", model.oldestCaptured == Integer.MIN_VALUE ? "Integer.MIN_VALUE" : String.valueOf(model.oldestCaptured)).build());
        type.addField(FieldSpec.builder(int.class, "NEWEST_CAPTURED_PROTOCOL", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addJavadoc("The newest protocol a spec capture of BDS exists for: a palette of a newer protocol is encoded with the shape observed here.\n")
            .initializer("$L", model.newestCaptured == Integer.MAX_VALUE ? "Integer.MAX_VALUE" : String.valueOf(model.newestCaptured)).build());
        // Named by the data version, not the BDS build: a recapture of the same version with another build keeps the name
        model.windowProtocols.forEach((bds, protocol) -> {
            String version = model.dataVersions.get(protocol);
            if (version == null) {
                throw new GenerationException("the capture of BDS " + bds + " (window protocol " + protocol + ") names no data version");
            }
            type.addField(FieldSpec.builder(int.class, "V" + version.replace('.', '_'), Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .addJavadoc("The first protocol of data version $L, the window of its spec capture of BDS $L ({@code data/bds/$L/spec}): what\n"
                    + "the hand transforms compare {@code WireContext.protocol()} with where that version changed the wire.\n", version, bds, bds)
                .initializer("$L", protocol).build());
        });
        if (!model.windowProtocols.isEmpty()) {
            type.addMethod(window(model));
        }
        String captures = String.join(", ", model.windowProtocols.keySet());
        if (model.firstCustomBlockId != null) {
            type.addField(FieldSpec.builder(int.class, "CUSTOM_BLOCK_ID_START", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .addJavadoc("The {@code vanilla_block_data.block_id} of the first custom block: BDS numbers custom blocks from here, in\n"
                    + "every spec capture ($L).\n", captures)
                .initializer("$L", model.firstCustomBlockId).build());
        }
        if (model.blockItemIdPlusBlockId != null) {
            type.addField(FieldSpec.builder(int.class, "BLOCK_ITEM_ID_PLUS_BLOCK_ID", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .addJavadoc("The item of a custom block has the runtime id {@code BLOCK_ITEM_ID_PLUS_BLOCK_ID - block_id} in every spec\n"
                    + "capture ($L).\n", captures)
                .initializer("$L", model.blockItemIdPlusBlockId).build());
        }
        type.addMethod(MethodSpec.methodBuilder("keys").addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(ParameterizedTypeName.get(ClassName.get(Class.class), com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class)), "type")
            .addParameter(com.palantir.javapoet.ArrayTypeName.of(ApiSource.STRING), "keys").varargs()
            .addStatement("$T<$T, $T> map = new $T<>()", ApiSource.MAP, ApiSource.STRING, ApiSource.STRING, linked)
            .beginControlFlow("for (int i = 0; i < keys.length; i += 2)").addStatement("map.put(keys[i], keys[i + 1])").endControlFlow()
            .addStatement("JSON_KEYS.put(type, $T.unmodifiableMap(map))", ClassName.get("java.util", "Collections")).build());
        return type.build();
    }

    /**
     * {@code window(protocol)}: the first protocol of the capture window whose shapes the encoders write for a protocol, as
     * they compare it with the {@code V*} constants: the newest window that starts at or below it, the oldest below that.
     */
    private static MethodSpec window(ApiModel model) {
        List<Integer> starts = model.windowProtocols.values().stream().distinct().sorted(Comparator.reverseOrder()).toList();
        MethodSpec.Builder method = MethodSpec.methodBuilder("window").addModifiers(Modifier.PUBLIC, Modifier.STATIC).returns(int.class)
            .addJavadoc("The first protocol of the capture window the encoders use for a protocol (the keys of {@link #GATED} and\n"
                + "{@link #EXPERIMENT_OVERLAYS}): the newest window that starts at or below it; the oldest window for an older protocol.\n\n"
                + "@param protocol a protocol version\n@return the first protocol of its window\n")
            .addParameter(int.class, "protocol");
        for (int start : starts.subList(0, starts.size() - 1)) {
            method.beginControlFlow("if (protocol >= $L)", start).addStatement("return $L", start).endControlFlow();
        }
        return method.addStatement("return $L", starts.getLast()).build();
    }

    private static void descriptors(CodeBlock.Builder init, ClassName cls, ObjType o) {
        List<CodeBlock> pairs = new ArrayList<>();
        for (Field f : o.fields) {
            if (f.descriptor != null && f.type instanceof Scalar s && s.kind() == ScalarKind.STRING) {
                pairs.add(CodeBlock.of("$S, $S", f.java, f.descriptor));
            }
        }
        if (!pairs.isEmpty()) {
            init.addStatement("DESCRIPTORS.put($T.class, $L)", cls, mapOf(pairs));
        }
    }

    /** {@code Map.of(k, v, ...)}, which takes at most ten pairs; {@code Map.ofEntries(Map.entry(k, v), ...)} past that. */
    /** {@code EXPERIMENT_OVERLAYS}: the toggles of the overlays of every component window and envelope window, per protocol. */
    private static CodeBlock overlays(ApiModel model) {
        Map<Integer, java.util.TreeSet<String>> toggles = new java.util.TreeMap<>();
        java.util.function.Consumer<com.google.gson.JsonObject> add = window -> {
            if (window.has(dev.opencollab.paletter.tools.model.MappingWindows.EXPERIMENTS)) {
                java.util.Set<String> names = window.getAsJsonObject(dev.opencollab.paletter.tools.model.MappingWindows.EXPERIMENTS).keySet();
                window.getAsJsonArray("protocols").forEach(p -> toggles.computeIfAbsent(p.getAsInt(), k -> new java.util.TreeSet<>()).addAll(names));
            }
        };
        for (Comp c : model.components) {
            c.wireWindows.forEach(w -> add.accept(w.mapping()));
        }
        model.envelope.values().forEach(windows -> windows.forEach(w -> add.accept(w.getAsJsonObject())));
        List<CodeBlock> pairs = new ArrayList<>();
        toggles.forEach((protocol, names) -> pairs.add(CodeBlock.of("$L, $T.of($L)", protocol, java.util.Set.class,
            CodeBlock.join(names.stream().map(name -> CodeBlock.of("$S", name)).toList(), ", "))));
        return pairs.isEmpty() ? CodeBlock.of("$T.of()", ApiSource.MAP) : mapOf(pairs);
    }

    static CodeBlock mapOf(List<CodeBlock> pairs) {
        if (pairs.size() <= 10) {
            return CodeBlock.of("$T.of($L)", ApiSource.MAP, CodeBlock.join(pairs, ", "));
        }
        List<CodeBlock> entries = pairs.stream().map(p -> CodeBlock.of("$T.entry($L)", ApiSource.MAP, p)).toList();
        return CodeBlock.of("$T.ofEntries($L)", ApiSource.MAP, CodeBlock.join(entries, ", "));
    }

    private static void keys(CodeBlock.Builder init, ClassName cls, ObjType o) {
        List<CodeBlock> pairs = new ArrayList<>();
        for (Field f : o.fields) {
            if (f.json != null && f.keyedExtraOf == null) {
                pairs.add(CodeBlock.of("$S, $S", f.json, f.java));
            }
        }
        init.addStatement("keys($T.class$L)", cls, pairs.isEmpty() ? "" : CodeBlock.of(", $L", CodeBlock.join(pairs, ", ")));
    }
}

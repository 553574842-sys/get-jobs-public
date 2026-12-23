package com.getjobs.application.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ResumeTemplates {
    public record Template(String id, String name, String group, String layout, String header, String heading,
                           String accent, String banner) {
        boolean reference() { return id.startsWith("reference-"); }
    }

    private static final List<Template> ALL = load();
    private static final Map<String, Template> BY_ID = ALL.stream()
            .collect(Collectors.toUnmodifiableMap(Template::id, Function.identity()));

    private ResumeTemplates() {}

    public static List<Template> all() { return ALL; }
    static Template find(String id) { return BY_ID.get(id); }

    private static List<Template> load() {
        try (InputStream resource = ResumeTemplates.class.getResourceAsStream("/resume-templates.json")) {
            return List.copyOf(new ObjectMapper().readValue(resource, new TypeReference<List<Template>>() {}));
        } catch (IOException error) {
            throw new IllegalStateException("无法载入简历模板", error);
        }
    }
}

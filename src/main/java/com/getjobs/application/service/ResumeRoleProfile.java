package com.getjobs.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class ResumeRoleProfile {
    private ResumeRoleProfile() {}

    public record Listing(int id, String title, String company, String platform, String url, List<String> requirements) {}
    public record Ability(String name, String description, List<Integer> sources, int employers) {}
    public record Profile(String role, List<Listing> jobs, List<Ability> abilities, List<String> platforms, String notes) {}

    private record RawListing(int id, String title, String company, String url, List<String> requirements) {}
    private record RawAbility(String name, String description, List<Integer> sources) {}
    private record Raw(List<RawListing> jobs, List<RawAbility> abilities, String notes) {}

    static Profile parse(ObjectMapper json, String role, String value) {
        try {
            String plain = value.strip();
            if (plain.startsWith("```") && plain.endsWith("```") && plain.indexOf('\n') >= 0)
                plain = plain.substring(plain.indexOf('\n') + 1, plain.length() - 3).strip();
            Raw raw = json.readValue(plain, Raw.class);
            if (raw == null || raw.jobs() == null || raw.abilities() == null) throw invalid();
            Map<Integer, Listing> jobs = new LinkedHashMap<>();
            Set<String> seen = new HashSet<>();
            for (RawListing row : raw.jobs()) {
                if (row == null || row.id() < 1 || jobs.containsKey(row.id())) continue;
                String title = text(row.title(), 160), company = text(row.company(), 120);
                String url = text(row.url(), 1200), platform = platform(url);
                if (title.isEmpty() || company.isEmpty() || platform.isEmpty() || row.requirements() == null) continue;
                var requirements = row.requirements().stream().map(item -> text(item, 350))
                        .filter(item -> !item.isEmpty()).distinct().limit(6).toList();
                if (requirements.isEmpty() || !seen.add(url.split("#", 2)[0])) continue;
                jobs.put(row.id(), new Listing(row.id(), title, company, platform, url, requirements));
                if (jobs.size() == 10) break;
            }
            Set<String> names = new HashSet<>();
            List<Ability> abilities = new ArrayList<>();
            for (RawAbility row : raw.abilities()) {
                if (row == null || row.sources() == null) continue;
                String name = text(row.name(), 80), description = text(row.description(), 350);
                var sources = row.sources().stream().filter(jobs::containsKey).distinct().toList();
                int employers = (int) sources.stream().map(jobs::get).map(Listing::company)
                        .map(company -> company.toLowerCase(Locale.ROOT).replaceAll("\\s+", "")).distinct().count();
                if (name.isEmpty() || description.isEmpty() || employers < 2 || !names.add(name)) continue;
                abilities.add(new Ability(name, description, sources, employers));
            }
            var ranked = abilities.stream().sorted(Comparator.comparingInt(Ability::employers).reversed()
                    .thenComparing(Ability::name)).limit(10).toList();
            var platforms = jobs.values().stream().map(Listing::platform).distinct().toList();
            return new Profile(role, List.copyOf(jobs.values()), ranked, platforms, text(raw.notes(), 800));
        } catch (JsonProcessingException error) {
            throw invalid();
        }
    }

    static String platform(String address) {
        try {
            URI url = URI.create(address);
            if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || url.getRawUserInfo() != null) return "";
            String host = url.getHost().toLowerCase(Locale.ROOT);
            String path = url.getPath().toLowerCase(Locale.ROOT);
            if (isDomain(host, "zhipin.com") && path.startsWith("/job_detail/")) return "BOSS直聘";
            if (isDomain(host, "liepin.com") && (path.startsWith("/job/") || path.startsWith("/lptjob/"))) return "猎聘";
            if (isDomain(host, "zhaopin.com") && path.startsWith("/jobdetail/")) return "智联招聘";
            if (isDomain(host, "51job.com") && (path.contains("/jobdetail") || path.matches("/[^/]+/\\d+\\.html"))) return "前程无忧";
            if (isDomain(host, "linkedin.com") && path.contains("/jobs/view/")) return "LinkedIn";
        } catch (IllegalArgumentException ignored) {
            // Drop malformed source links.
        }
        return "";
    }

    private static boolean isDomain(String host, String base) {
        return host.equals(base) || host.endsWith("." + base);
    }

    private static String text(String value, int max) {
        return value != null && value.length() <= max ? value.strip() : "";
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "岗位分析返回格式有误，请重试或粘贴一份 JD。");
    }
}

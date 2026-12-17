package com.yubai.blog.content;

import org.springframework.web.server.ResponseStatusException;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

final class MarkdownImport {
    private static final Pattern END = Pattern.compile("(?m)^---[ \\t]*$");

    private static final Pattern UUID_SLUG = Pattern.compile(
            "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    static String prepare(String name, String raw, LocalDate today, Predicate<String> slugExists) {
        if (raw.indexOf('\0') >= 0) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        String body = raw.replaceFirst("^\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        var fields = new LinkedHashMap<String, Object>();
        if (body.startsWith("---\n")) {
            var end = END.matcher(body);
            if (end.find(4)) {
                fields.putAll(parse(body.substring(4, end.start())));
                body = body.substring(end.end()).replaceFirst("^\n", "");
            }
        }
        if (blank(fields.get("title"))) fields.put("title", name.substring(0, name.length() - 3));
        Object slug = fields.get("slug");
        if (!(slug instanceof String value) || !UUID_SLUG.matcher(value).matches()
                || slugExists.test(MarkdownParser.sanitizeSlug(value))) {
            String generated;
            do {
                generated = UUID.randomUUID().toString();
            } while (slugExists.test(generated));
            fields.put("slug", generated);
        }
        if (blank(fields.get("date"))) fields.put("date", today.toString());
        fields.put("visibility", "private");
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setSplitLines(false);
        return "---\n" + new Yaml(options).dump(fields) + "---\n" + body;
    }

    private static boolean blank(Object value) {
        return value == null || value instanceof String text && text.isBlank();
    }

    private static Map<String, Object> parse(String text) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        var fields = new LinkedHashMap<String, Object>();
        try {
            Object loaded = new Yaml(new SafeConstructor(options)).load(text);
            if (loaded == null) return fields;
            if (!(loaded instanceof Map<?, ?> map)) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
            for (var pair : map.entrySet()) {
                if (!(pair.getKey() instanceof String key)) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                Object value = pair.getValue();
                if (value instanceof Date date && (key.equals("date") || key.equals("updated")))
                    value = date.toInstant().atZone(ZoneOffset.UTC).toLocalDate().toString();
                fields.put(key, value);
            }
            return fields;
        } catch (YAMLException ex) {
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY, null, ex);
        }
    }
}

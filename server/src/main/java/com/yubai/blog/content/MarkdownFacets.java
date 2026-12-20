package com.yubai.blog.content;

import org.springframework.web.server.ResponseStatusException;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.ScalarNode;

import java.io.StringReader;
import java.util.regex.Pattern;

import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

final class MarkdownFacets {
    private static final Pattern END = Pattern.compile("(?m)^---[ \\t]*$");

    static String update(String raw, String category, String tags) {
        return replace(raw, java.util.Set.of("category", "tags"), "category: " + category + "\ntags: " + tags + "\n");
    }

    static String cover(String raw, String quoted) {
        return replace(raw, java.util.Set.of("cover"), quoted.isEmpty() ? "" : "cover: " + quoted + "\n");
    }

    private static String replace(String raw, java.util.Set<String> keys, String replacement) {
        String bom = raw.startsWith("\uFEFF") ? "\uFEFF" : "";
        String text = raw.substring(bom.length());
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        String fields = replacement.replace("\n", nl);
        if (!text.startsWith("---" + nl))
            return bom + "---" + nl + fields + "visibility: private" + nl + "---" + nl + text;
        int start = 3 + nl.length();
        var fence = END.matcher(text);
        if (!fence.find(start)) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        String header = text.substring(start, fence.start());
        // 按 YAML 节点定位顶层字段，保留其他属性、注释及正文原文。
        var lines = header.split("(?<=\n)", -1);
        try {
            var root = new Yaml().compose(new StringReader(header));
            if (root != null) {
                if (!(root instanceof MappingNode map) || map.getFlowStyle() == DumperOptions.FlowStyle.FLOW)
                    throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                for (var pair : map.getValue()) {
                    if (!(pair.getKeyNode() instanceof ScalarNode key) || key.getStartMark().getColumn() != 0)
                        throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                    if (!keys.contains(key.getValue())) continue;
                    var end = pair.getValueNode().getEndMark();
                    int limit = end.getLine() + (end.getColumn() == 0 ? 0 : 1);
                    if (limit <= key.getStartMark().getLine()) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                    for (int i = key.getStartMark().getLine(); i < limit; i++) lines[i] = "";
                }
            }
        } catch (YAMLException ex) {
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY, null, ex);
        }
        return bom + "---" + nl + fields + String.join("", lines) + text.substring(fence.start());
    }
}

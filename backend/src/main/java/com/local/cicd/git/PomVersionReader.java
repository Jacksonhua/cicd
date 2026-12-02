package com.local.cicd.git;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

@Component
public class PomVersionReader {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_DEPTH = 10;

    public String read(Path pomFile) {
        if (!Files.isRegularFile(pomFile)) {
            throw new PomVersionException("pom.xml 不存在: " + pomFile);
        }
        try {
            return parse(Files.readString(pomFile, StandardCharsets.UTF_8));
        } catch (PomVersionException e) {
            throw e;
        } catch (Exception e) {
            throw new PomVersionException("读取 pom 失败: " + pomFile, e);
        }
    }

    public String parse(String xml) {
        Element project = root(xml);
        String raw = directText(project, "version");
        if (isBlank(raw)) {
            Element parent = directChild(project, "parent");
            raw = parent == null ? null : directText(parent, "version");
        }
        if (isBlank(raw)) {
            throw new PomVersionException("pom 中没有 version，也没有可继承的 parent version");
        }
        return interpolate(raw, properties(project));
    }

    private static String interpolate(String raw, Map<String, String> properties) {
        String value = raw;
        for (int depth = 0; depth < MAX_DEPTH && value.contains("${"); depth++) {
            Matcher matcher = PLACEHOLDER.matcher(value);
            StringBuilder out = new StringBuilder();
            boolean replaced = false;
            while (matcher.find()) {
                String key = matcher.group(1);
                String replacement = properties.get(key);
                if (replacement == null) {
                    throw new PomVersionException("无法解析版本占位符: " + key);
                }
                matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
                replaced = true;
            }
            matcher.appendTail(out);
            value = out.toString();
            if (!replaced) {
                break;
            }
        }
        if (value.contains("${")) {
            throw new PomVersionException("版本占位符无法解析: " + value);
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static Map<String, String> properties(Element project) {
        Map<String, String> map = new HashMap<>();
        Element props = directChild(project, "properties");
        if (props == null) {
            return map;
        }
        NodeList children = props.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                map.put(node.getNodeName(), node.getTextContent().trim());
            }
        }
        return map;
    }

    private static Element root(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder builder = factory.newDocumentBuilder();
            // 坏 pom 由 PomVersionException 统一归因，避免 Xerces 直接写 stderr 污染构建日志
            builder.setErrorHandler(new ErrorHandler() {
                @Override
                public void warning(SAXParseException exception) {
                    // 忽略告警
                }

                @Override
                public void error(SAXParseException exception) throws SAXException {
                    throw exception;
                }

                @Override
                public void fatalError(SAXParseException exception) throws SAXException {
                    throw exception;
                }
            });
            Document document = builder.parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            return document.getDocumentElement();
        } catch (Exception e) {
            throw new PomVersionException("pom XML 解析失败", e);
        }
    }

    private static Element directChild(Element parent, String name) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && name.equals(node.getNodeName())) {
                return (Element) node;
            }
        }
        return null;
    }

    private static String directText(Element parent, String name) {
        Element child = directChild(parent, name);
        return child == null ? null : child.getTextContent().trim();
    }
}

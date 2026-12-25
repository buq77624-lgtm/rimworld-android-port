package com.local.waylith.port;

import java.io.*;
import java.util.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Read just the metadata of an XML save. Never build the map object tree. */
final class SaveOrder extends DefaultHandler {
    static String availableName(File xml, File rml, String base) {
        String name = base;
        for (int i = 2; new File(xml, name + ".xml").exists() || new File(rml, name + ".rml").exists(); i++)
            name = base + " (" + i + ")";
        return name;
    }

    private static final class Done extends SAXException {}
    private final List<String> ids = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();
    private String group, version = "";
    private boolean meta;

    @Override public void startElement(String uri, String local, String tag, Attributes attrs) throws SAXException {
        if ("meta".equals(tag)) meta = true;
        if ("game".equals(tag)) throw new Done();
        if (meta && ("modIds".equals(tag) || "modNames".equals(tag))) group = tag;
        text.setLength(0);
    }
    @Override public void characters(char[] data, int start, int length) throws SAXException {
        if (text.length() + length > 8192) throw new SAXException("Invalid header");
        text.append(data, start, length);
    }
    @Override public void endElement(String uri, String local, String tag) throws SAXException {
        if (!meta) return;
        if ("meta".equals(tag)) throw new Done();
        if ("gameVersion".equals(tag)) version = text.toString().trim();
        if ("li".equals(tag) && group != null)
            ("modIds".equals(group) ? ids : names).add(text.toString().trim());
        if (tag.equals(group)) group = null;
    }
    @Override public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
        throw new SAXException("External references unsupported");
    }

    private static String key(String id) {
        String k = id.trim().toLowerCase(Locale.ROOT);
        return k.endsWith("_steam") ? k.substring(0,k.length()-6) : k;
    }

    static String compare(File save, List<String> active) throws Exception {
        SaveOrder header = new SaveOrder();
        try (InputStream in = new BufferedInputStream(new FileInputStream(save))) {
            // Reject DTDs before parsing, including external entity declarations.
            in.mark(4096);
            byte[] prefix = new byte[4096];
            int n = in.read(prefix);
            if (n <= 0) throw new EOFException();
            String start = new String(prefix, 0, n, "UTF-8");
            if (!start.contains("<meta>") || start.contains("<!DOCTYPE")) throw new IOException("Invalid save header");
            in.reset();
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(false);
            try { f.newSAXParser().parse(in, header); }
            catch (Done done) { return header.report(active); }
        }
        throw new IOException("Incomplete header");
    }

    private String report(List<String> active) throws IOException {
        if (ids.isEmpty()) throw new IOException("No mod list");
        Map<String,String> saved = new LinkedHashMap<>();
        for (int i=0; i<ids.size(); i++) {
            String id = key(ids.get(i));
            if (id.isEmpty()) throw new IOException("Empty mod ID");
            saved.put(id, i<names.size() && !names.get(i).isEmpty() ? names.get(i) : id);
        }
        Set<String> now = new LinkedHashSet<>();
        for (String id : active) now.add(key(id));
        StringBuilder result = new StringBuilder("存档版本 ").append(version.isEmpty() ? "未知" : version)
            .append("\n存档 ").append(ids.size()).append(" 项 · 当前已保存 ").append(active.size()).append(" 项\n");
        if (saved.size()!=ids.size() || now.size()!=active.size())
            result.append("\n存在重复 ID，以下按首次出现的位置比较。\n");
        List<String> common = new ArrayList<>(saved.keySet());
        common.retainAll(now);
        List<String> current = new ArrayList<>(now);
        current.retainAll(saved.keySet());
        if (saved.size()==now.size() && common.size()==saved.size() && common.equals(current)
                && saved.size()==ids.size() && now.size()==active.size())
            return result.append("\n模组 ID 与顺序一致。未比较模组文件版本。").toString();
        for (String id : saved.keySet()) if (!now.contains(id))
            result.append("\n未启用 · ").append(saved.get(id));
        for (String id : now) if (!saved.containsKey(id))
            result.append("\n额外启用 · ").append(id);
        for (int i=0; i<common.size(); i++) if (!common.get(i).equals(current.get(i))) {
            result.append("\n\n共有模组顺序不同，首处分歧在第 ").append(i+1)
                  .append(" 项\n存档 · ").append(saved.get(common.get(i)))
                  .append("\n当前 · ").append(saved.get(current.get(i)));
            break;
        }
        return result.append("\n\n未启用不代表未安装。仅对比已保存的配置。").toString();
    }
}

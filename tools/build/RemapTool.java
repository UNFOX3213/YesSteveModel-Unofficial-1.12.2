import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Two related jobs for classes that are recompiled against MCP-named stubs but have to live
 * inside a jar whose Minecraft references are already remapped to SRG names.
 *
 * <p>
 * `check <class|dir>...`
 *   Lists every method reference to net/minecraft/** and flags the ones that still look like MCP
 *   names (i.e. neither &lt;init&gt;/&lt;clinit&gt; nor func_/field_). Those are exactly the references
 *   that would blow up at runtime with NoSuchMethodError, so this is the guard that keeps the
 *   mistake from being shipped.
 *
 * <p>
 * `remap <classFile> <mcpName>=<srgName>...`
 *   Rewrites those names in place. Only CONSTANT_Utf8 entries are touched, so nothing else can be
 *   hit by accident. A replacement may change length: constant pool entries are only referenced by
 *   index, never by file offset, so the pool can be rebuilt and the rest of the class appended
 *   verbatim.
 */
public class RemapTool {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            return;
        }
        if ("check".equals(args[0])) {
            int flagged = check(java.util.Arrays.copyOfRange(args, 1, args.length));
            if (flagged > 0) {
                System.out.println();
                System.out.println(flagged + " reference(s) still use MCP names - add them to srg-map.txt.");
                System.exit(1);
            }
            return;
        }
        if ("remap".equals(args[0])) {
            Map<String, String> map = parseMap(java.util.Arrays.copyOfRange(args, 2, args.length));
            remap(Paths.get(args[1]), map);
            return;
        }
        usage();
        System.exit(2);
    }

    private static void usage() {
        System.out.println("usage: RemapTool check <class|dir>...");
        System.out.println("       RemapTool remap <classFile> <mcp=srg>...");
    }

    private static Map<String, String> parseMap(String[] pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String p : pairs) {
            int eq = p.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("not a name=name mapping: " + p);
            }
            map.put(p.substring(0, eq), p.substring(eq + 1));
        }
        return map;
    }

    // ---------------------------------------------------------------- check

    private static int check(String[] targets) throws IOException {
        List<Path> files = new ArrayList<>();
        for (String t : targets) {
            Path p = Paths.get(t);
            if (Files.isDirectory(p)) {
                try (Stream<Path> s = Files.walk(p)) {
                    s.filter(x -> x.toString().endsWith(".class")).forEach(files::add);
                }
            } else {
                files.add(p);
            }
        }
        int flagged = 0;
        for (Path f : files) {
            Map<String, String> refs = minecraftMethodRefs(Files.readAllBytes(f));
            for (Map.Entry<String, String> e : refs.entrySet()) {
                String name = e.getKey();
                boolean srg = name.startsWith("func_") || name.startsWith("field_")
                        || name.equals("<init>") || name.equals("<clinit>");
                if (!srg) {
                    System.out.println("MCP NAME\t" + f + "\t" + e.getValue() + "." + name);
                    flagged++;
                }
            }
        }
        if (flagged == 0) {
            System.out.println("check: no MCP-named Minecraft references");
        }
        return flagged;
    }

    /** Collects "owner.name" -> name for every Minecraft method reference in the class. */
    private static Map<String, String> minecraftMethodRefs(byte[] b) {
        int count = u2(b, 8);
        String[] utf8 = new String[count];
        int[] classNameIndex = new int[count];
        int[] natNameIndex = new int[count];
        int[] refClassIndex = new int[count];
        int[] refNatIndex = new int[count];

        int p = 10;
        for (int i = 1; i < count; i++) {
            int tag = b[p] & 0xFF;
            switch (tag) {
                case 1: {
                    int len = u2(b, p + 1);
                    utf8[i] = new String(b, p + 3, len, StandardCharsets.UTF_8);
                    p += 3 + len;
                    break;
                }
                case 7: // Class
                    classNameIndex[i] = u2(b, p + 1);
                    p += 3;
                    break;
                case 12: // NameAndType
                    natNameIndex[i] = u2(b, p + 1);
                    p += 5;
                    break;
                case 9: // Fieldref
                case 10: // Methodref
                case 11: // InterfaceMethodref
                    refClassIndex[i] = u2(b, p + 1);
                    refNatIndex[i] = u2(b, p + 3);
                    p += 5;
                    break;
                case 3:
                case 4:
                    p += 5;
                    break;
                case 5:
                case 6:
                    p += 9;
                    i++;
                    break;
                case 8:
                case 16:
                case 19:
                case 20:
                    p += 3;
                    break;
                case 17:
                case 18:
                    p += 5;
                    break;
                case 15:
                    p += 4;
                    break;
                default:
                    throw new IllegalStateException("unknown constant pool tag " + tag);
            }
        }

        Map<String, String> out = new TreeMap<>();
        for (int i = 1; i < count; i++) {
            if (refClassIndex[i] == 0) {
                continue;
            }
            String owner = utf8[classNameIndex[refClassIndex[i]]];
            if (owner == null || !owner.startsWith("net/minecraft/")) {
                continue;
            }
            String name = utf8[natNameIndex[refNatIndex[i]]];
            if (name != null) {
                out.put(name, owner);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- remap

    private static void remap(Path path, Map<String, String> map) throws IOException {
        byte[] original = Files.readAllBytes(path);
        // Only rewrite the mappings this particular class actually contains. Different classes
        // reference different subsets of the Minecraft API, so demanding that every mapping in
        // srg-map.txt appear in every class would make the table impossible to extend.
        // Anything left un-remapped is still caught by the `check` pass build.ps1 runs afterwards.
        Map<String, String> present = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (containsUtf8(original, e.getKey())) {
                present.put(e.getKey(), e.getValue());
            }
        }
        if (present.isEmpty()) {
            System.out.println("nothing to remap in " + path.getFileName());
            return;
        }
        Files.write(path, rewrite(original, present));
        System.out.println("remapped " + present.size() + " entrie(s) in " + path.getFileName()
                + " " + present.keySet());
    }

    private static boolean containsUtf8(byte[] b, String needle) {
        int count = u2(b, 8);
        int p = 10;
        for (int i = 1; i < count; i++) {
            int tag = b[p] & 0xFF;
            if (tag == 1) {
                int len = u2(b, p + 1);
                if (new String(b, p + 3, len, StandardCharsets.UTF_8).equals(needle)) {
                    return true;
                }
                p += 3 + len;
                continue;
            }
            p += entrySize(b, p, tag);
            if (tag == 5 || tag == 6) {
                i++;
            }
        }
        return false;
    }

    private static byte[] rewrite(byte[] b, Map<String, String> map) {
        int count = u2(b, 8);
        int p = 10;
        int replaced = 0;
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        for (int i = 1; i < count; i++) {
            int tag = b[p] & 0xFF;
            if (tag == 1) {
                int len = u2(b, p + 1);
                String s = new String(b, p + 3, len, StandardCharsets.UTF_8);
                String to = map.get(s);
                if (to != null) {
                    byte[] nb = to.getBytes(StandardCharsets.UTF_8);
                    out.write(1);
                    out.write((nb.length >> 8) & 0xFF);
                    out.write(nb.length & 0xFF);
                    out.write(nb, 0, nb.length);
                    replaced++;
                    p += 3 + len;
                    continue;
                }
                out.write(b, p, 3 + len);
                p += 3 + len;
                continue;
            }
            int size = entrySize(b, p, tag);
            out.write(b, p, size);
            p += size;
            if (tag == 5 || tag == 6) {
                i++;
            }
        }
        if (replaced != map.size()) {
            throw new IllegalStateException("expected " + map.size() + " rewrites but made " + replaced);
        }
        byte[] pool = out.toByteArray();
        byte[] result = new byte[10 + pool.length + (b.length - p)];
        System.arraycopy(b, 0, result, 0, 10);
        System.arraycopy(pool, 0, result, 10, pool.length);
        System.arraycopy(b, p, result, 10 + pool.length, b.length - p);
        return result;
    }

    private static int entrySize(byte[] b, int p, int tag) {
        switch (tag) {
            case 3:
            case 4:
                return 5;
            case 5:
            case 6:
                return 9;
            case 7:
            case 8:
            case 16:
            case 19:
            case 20:
                return 3;
            case 9:
            case 10:
            case 11:
            case 12:
            case 17:
            case 18:
                return 5;
            case 15:
                return 4;
            default:
                throw new IllegalStateException("unknown constant pool tag " + tag + " at offset " + p);
        }
    }

    private static int u2(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }
}

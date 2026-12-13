package desu.inugram.core.engines;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class EngineArchive {
    public static final String ABI = "arm64-v8a";
    public static final String NATIVE = "jni/" + ABI + "/";
    private static final String ASSETS = "assets/chaquopy/";
    private static final String BOOTSTRAP = ASSETS + "bootstrap-native/" + ABI + "/";
    private static final Pattern VERSION = Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.-]+)?");
    private static final Pattern MODULE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.+-]{0,120}\\.so");
    private static final Set<String> SHARED = new HashSet<>(Arrays.asList(
        NATIVE + "libinu_native.so", NATIVE + "liblsplant.so",
        NATIVE + "libshadowhook.so", NATIVE + "libshadowhook_nothing.so"
    ));
    private static final Set<String> PYTHON = new HashSet<>(Arrays.asList(
        "dex/classes.dex", "dex/classes2.dex", ASSETS + "build.json", ASSETS + "cacert.pem",
        ASSETS + "bootstrap.imy", ASSETS + "app.imy", ASSETS + "stdlib-common.imy",
        ASSETS + "stdlib-" + ABI + ".imy", ASSETS + "requirements-common.imy",
        BOOTSTRAP + "java/chaquopy.so", NATIVE + "libc++_shared.so",
        NATIVE + "libchaquopy_java.so", NATIVE + "libpython3.so", NATIVE + "libpython3.11.so",
        NATIVE + "libcrypto_chaquopy.so", NATIVE + "libssl_chaquopy.so", NATIVE + "libsqlite3_chaquopy.so",
        NATIVE + "libcrypto_python.so", NATIVE + "libssl_python.so", NATIVE + "libsqlite3_python.so"
    ));

    private EngineArchive() {}

    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid engine archive");
    }

    private static boolean allowed(String name, boolean python) {
        if (SHARED.contains(name)) return true;
        if (!python) return false;
        return PYTHON.contains(name) || name.equals(ASSETS + "requirements-" + ABI + ".imy") ||
            (name.startsWith(BOOTSTRAP) && MODULE.matcher(name.substring(BOOTSTRAP.length())).matches());
    }

    private static String hex(byte[] digest) {
        StringBuilder out = new StringBuilder(64);
        for (byte b : digest) {
            out.append(Character.forDigit((b & 255) >>> 4, 16));
            out.append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    private static void checkHeader(String name, byte[] header, int count) throws IOException {
        if (name.endsWith(".so")) {
            require(count >= 20 && header[0] == 127 && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                && header[4] == 2 && header[5] == 1 && header[6] == 1 && header[16] == 3 && header[17] == 0
                && (header[18] & 255) == 183 && header[19] == 0);
        } else if (name.endsWith(".dex")) {
            require(count >= 8 && header[0] == 'd' && header[1] == 'e' && header[2] == 'x' &&
                header[3] == '\n' && header[7] == 0);
        }
    }

    public static void unpack(InputStream input, File stage, String id, String host, String version)
            throws IOException, GeneralSecurityException {
        boolean python = "extera".equals(id);
        require(python || "inugram".equals(id));
        require(host.matches("[0-9a-f]{40}") && version.length() <= 96 && VERSION.matcher(version).matches());
        String[] existing = stage.list();
        require(existing != null && existing.length == 0);
        File root = stage.getCanonicalFile();
        TreeMap<String, String> rows = new TreeMap<>();
        byte[] manifest = null;
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; zip.closeEntry()) {
                String name = entry.getName();
                require(!entry.isDirectory());
                if ("engine.json".equals(name)) {
                    require(manifest == null);
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    for (int read; (read = zip.read(buffer)) != -1;) {
                        require(bytes.size() + read <= 64 * 1024);
                        bytes.write(buffer, 0, read);
                    }
                    manifest = bytes.toByteArray();
                    continue;
                }
                require(rows.size() < 256 && !rows.containsKey(name) && allowed(name, python));
                File file = new File(root, name);
                require(file.equals(file.getCanonicalFile()));
                File parent = file.getParentFile();
                require(parent.mkdirs() || parent.isDirectory());
                require(file.createNewFile());
                MessageDigest hash = MessageDigest.getInstance("SHA-256");
                long size = 0;
                byte[] header = new byte[20];
                try (FileOutputStream output = new FileOutputStream(file)) {
                    require(file.setReadOnly());
                    for (int read; (read = zip.read(buffer)) != -1;) {
                        total += read;
                        require(total <= EnginePackIntegrity.MAX_PACK_BYTES);
                        if (size < header.length) {
                            System.arraycopy(buffer, 0, header, (int) size, Math.min(read, header.length - (int) size));
                        }
                        hash.update(buffer, 0, read);
                        output.write(buffer, 0, read);
                        size += read;
                    }
                }
                require(size > 0 && size == file.length());
                checkHeader(name, header, (int) size);
                rows.put(name, "{\"path\":\"" + name + "\",\"sha256\":\"" + hex(hash.digest()) + "\",\"size\":" + size + "}");
            }
        }
        require(manifest != null && rows.keySet().containsAll(SHARED) && (!python || rows.keySet().containsAll(PYTHON)));
        String expected = "{\"abi\":\"" + ABI + "\",\"engineId\":\"" + id + "\",\"files\":[" +
            String.join(",", rows.values()) + "],\"hostApi\":1,\"hostBuild\":\"" + host +
            "\",\"schema\":1,\"version\":\"" + version + "\"}\n";
        require(Arrays.equals(manifest, expected.getBytes(StandardCharsets.UTF_8)));
    }
}

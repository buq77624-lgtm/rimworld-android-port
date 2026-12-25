package com.local.waylith.port;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Never expose a partial .rws to the game or overwrite an earlier backup. */
final class SaveBackup {
    static File create(File source, File dir, String base) throws IOException {
        long size = source.length(), modified = source.lastModified();
        if (!source.isFile() || size <= 0) throw new IOException("源存档不可读");
        File pending = File.createTempFile(".save-", ".part", dir);
        try {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(pending)) {
                Files.copy(source.toPath(), out);
                out.getFD().sync();
            }
            if (pending.length() != size || source.length() != size || source.lastModified() != modified)
                throw new IOException("备份期间存档已变更，请重试");
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String prefix = base + "_备份_" + stamp;
            for (int i = 0; i < 1000; i++) {
                File dst = new File(dir, prefix + (i == 0 ? "" : "_" + i) + ".rws");
                try {
                    Files.move(pending.toPath(), dst.toPath());
                    return dst;
                } catch (java.nio.file.FileAlreadyExistsException occupied) { /* next free suffix */ }
            }
            throw new IOException("同名备份过多");
        } finally {
            if (pending.exists()) pending.delete();
        }
    }
}

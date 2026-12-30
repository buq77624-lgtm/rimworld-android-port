package com.local.waylith.port;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Inspect the central directory before opening entries. Java's ZipEntry omits Unix file type bits. */
final class SourceArchive {
    static final long MAX_DOWNLOAD=300L<<20, MAX_TOTAL=1024L<<20, MAX_FILE=256L<<20;
    private static final int MAX_ENTRIES=30000;

    static String path(String path) throws IOException {
        if (path.endsWith("/")) path=path.substring(0,path.length()-1);
        String[] parts=path.split("/",-1);
        if (parts.length>40 || path.length()>512 || path.contains("\\") || path.contains(":") ||
            path.matches("(?s).*\\p{Cntrl}.*")) throw new IOException("归档路径无效");
        for (String p:parts)
            if (p.isEmpty() || p.equals(".") || p.equals("..") || p.length()>240)
                throw new IOException("归档含越界或无效路径");
        return path;
    }

    private static int u16(byte[] b,int i) { return (b[i]&255) | ((b[i+1]&255)<<8); }
    private static long u32(byte[] b,int i) { return u16(b,i) | ((long)u16(b,i+2)<<16); }
    private static void inspect(File zip) throws IOException {
        try (RandomAccessFile f=new RandomAccessFile(zip,"r")) {
            if (f.length()>MAX_DOWNLOAD) throw new IOException("归档超过 300 MB");
            byte[] end=new byte[(int)Math.min(65557,f.length())];
            f.seek(f.length()-end.length);
            f.readFully(end);
            int i=end.length-22;
            while (i>=0 && (u32(end,i)!=0x06054b50 || i+22+u16(end,i+20)!=end.length)) i--;
            if (i<0 || u32(end,i+4)!=0) throw new IOException("需要完整的 ZIP 文件，请检查下载地址");
            int count=u16(end,i+10);
            long start=u32(end,i+16), stop=f.length()-end.length+i;
            if (count==0 || count>MAX_ENTRIES || count!=u16(end,i+8) || start+u32(end,i+12)!=stop)
                throw new IOException("ZIP 目录异常、为空或超过 30000 项");
            f.seek(start);
            byte[] h=new byte[46];
            long total=0;
            for (int n=0;n<count;n++) {
                f.readFully(h);
                int kind=u16(h,40)&0xf000;
                if (u32(h,0)!=0x02014b50 || (u16(h,8)&1)!=0 || (kind!=0 && kind!=0x4000 && kind!=0x8000))
                    throw new IOException("不支持加密文件、符号链接或特殊文件");
                long size=u32(h,24);
                total+=size;
                if (size>MAX_FILE || total>MAX_TOTAL || size>Math.max(1L<<20,u32(h,20)*400L) || u16(h,28)>2048)
                    throw new IOException("解压大小、压缩比或路径长度超限");
                f.seek(f.getFilePointer()+u16(h,28)+u16(h,30)+u16(h,32));
            }
            if (f.getFilePointer()!=stop) throw new IOException("ZIP 目录长度不符");
        }
    }

    private static boolean omit(String relative) {
        for (String p:relative.toLowerCase(Locale.ROOT).split("/"))
            if (p.startsWith(".") || p.equals("__macosx")) return true;
        return false;
    }

    static String extract(File zip, File dest, String subdir, Runnable check) throws IOException {
        inspect(zip);
        if (!dest.mkdir()) throw new IOException("无法创建临时模组目录");
        try (ZipFile z=new ZipFile(zip)) {
            Set<String> seen=new HashSet<>();
            String prefix=null;
            long total=0;
            for (Enumeration<? extends ZipEntry> list=z.entries();list.hasMoreElements();) {
                check.run();
                ZipEntry entry=list.nextElement();
                String name=path(entry.getName());
                String lower=name.toLowerCase(Locale.ROOT);
                if (!seen.add(lower)) throw new IOException("压缩包包含重复路径");
                if (entry.isDirectory() || omit(name)) continue;
                if (!lower.equals("about/about.xml") && !lower.endsWith("/about/about.xml")) continue;
                String base=name.substring(0,name.length()-"About/About.xml".length());
                if (!subdir.isEmpty() && !base.equals(subdir+"/") && !base.endsWith("/"+subdir+"/")) continue;
                if (prefix!=null) throw new IOException("发现多个模组，请指定 subdir");
                prefix=base;
            }
            if (prefix==null) throw new IOException("指定位置缺少 About/About.xml");
            byte[] buf=new byte[65536];
            String boundary=dest.getCanonicalPath()+File.separator;
            for (Enumeration<? extends ZipEntry> list=z.entries();list.hasMoreElements();) {
                check.run();
                ZipEntry entry=list.nextElement();
                String name=entry.getName();
                if (entry.isDirectory() || !name.startsWith(prefix)) continue;
                String relative=name.substring(prefix.length());
                if (omit(relative)) continue;
                File out=new File(dest,relative);
                if (!out.getCanonicalPath().startsWith(boundary)) throw new IOException("归档路径越界");
                File parent=out.getParentFile();
                if ((!parent.isDirectory() && !parent.mkdirs()) || !out.createNewFile()) throw new IOException("无法创建模组文件");
                CRC32 crc=new CRC32();
                long length=0;
                try (InputStream in=z.getInputStream(entry); FileOutputStream stream=new FileOutputStream(out)) {
                    int n;
                    while ((n=in.read(buf))!=-1) {
                        check.run();
                        length+=n; total+=n;
                        if (length>MAX_FILE || total>MAX_TOTAL || length>entry.getSize()) throw new IOException("解压大小超限");
                        stream.write(buf,0,n);
                        crc.update(buf,0,n);
                    }
                }
                if (length!=entry.getSize() || crc.getValue()!=entry.getCrc()) throw new IOException("归档校验失败");
            }
        }
        return ModIdentity.read(dest).id;
    }
}

package com.local.waylith.port;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

/** Offline smoke tests. Compile with DashboardOrder.java and SaveBackup.java on Java 8+. */
public final class DashboardTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static int permutations;
    private static void testOrders(String prefix, String remaining) {
        if (!remaining.isEmpty()) {
            for (int i = 0; i < remaining.length(); ++i)
                testOrders(prefix + remaining.charAt(i) + ",", remaining.substring(0,i) + remaining.substring(i+1));
            return;
        }
        ++permutations;
        for (int from = 0; from < 6; ++from) for (int to = 0; to < 6; ++to) {
            DashboardOrder order = new DashboardOrder(6, prefix);
            String snapshot = order.encode();
            int moving = order.idAt(from);
            check(order.move(from,to) == (from != to));
            DashboardOrder restored = new DashboardOrder(6, order.encode());
            check(restored.idAt(to) == moving);
            for (int id = 0; id < 6; ++id) {
                int slot = restored.slotOf(id);
                check(restored.idAt(slot) == id);
                if (slot < 5) check(restored.slotOf(restored.idAt(slot + 1)) == slot + 1);
            }
            restored.move(to, from);
            check(snapshot.equals(restored.encode()));
        }
    }

    public static void main(String[] unused) throws Exception {
        testOrders("", "012345");
        check(permutations == 720);
        DashboardOrder broken = new DashboardOrder(6, "3,2,2,x,999,-2,0,");
        check("3,2,0,1,4,5".equals(broken.encode()));
        check(!broken.move(-1,0) && !broken.move(3,6));
        check("0,1,2,3,4,5".equals(new DashboardOrder(6,null).encode()));
        File sandbox = Files.createTempDirectory("rimegua-backup-test-").toFile();
        File source = new File(sandbox,"北极星.rws");
        byte[] data = new byte[262153];
        Arrays.fill(data,(byte)42);
        Files.write(source.toPath(),data);
        File a = SaveBackup.create(source,sandbox,"北极星");
        data[65537] = 73;
        Files.write(source.toPath(),data);
        File b = SaveBackup.create(source,sandbox,"北极星");
        check(!a.equals(b) && Files.readAllBytes(a.toPath())[65537]==42);
        check(Arrays.equals(Files.readAllBytes(b.toPath()),data));
        check(sandbox.list().length == 3);
        Files.delete(a.toPath());
        Files.delete(b.toPath());
        Files.delete(source.toPath());
        try { SaveBackup.create(source,sandbox,"北极星"); throw new AssertionError(); }
        catch (java.io.IOException expected) { check(sandbox.list().length == 0); }
        Files.delete(sandbox.toPath());
        System.out.println("PASS: 720 permutations, 25920 moves, invalid preferences, independent save copies");
    }
}

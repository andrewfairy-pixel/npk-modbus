
package id.batara.npk;

public class ModbusRtu {
    public static int crc16(byte[] d, int len) {
        int crc = 0xFFFF;
        for (int i = 0; i < len; i++) {
            crc ^= (d[i] & 0xFF);
            for (int b = 0; b < 8; b++) {
                if ((crc & 1) != 0) crc = (crc >> 1) ^ 0xA001;
                else crc >>= 1;
            }
        }
        return crc & 0xFFFF;
    }

    /** Request FC03: slave, start, count. CRC low byte dulu. */
    public static byte[] buildRead(int slave, int start, int count) {
        byte[] f = new byte[8];
        f[0] = (byte) slave;
        f[1] = 0x03;
        f[2] = (byte) (start >> 8);
        f[3] = (byte) start;
        f[4] = (byte) (count >> 8);
        f[5] = (byte) count;
        int crc = crc16(f, 6);
        f[6] = (byte) (crc & 0xFF);
        f[7] = (byte) (crc >> 8);
        return f;
    }

    /** Validasi respons; return array nilai register 16-bit, atau lempar Exception. */
    public static int[] parse(byte[] r, int len, int slave, int count) throws Exception {
        int expected = 5 + count * 2;
        if (len < 5) throw new Exception("Respons terlalu pendek (" + len + " byte)");
        if ((r[1] & 0x80) != 0) throw new Exception("Exception Modbus kode " + (r[2] & 0xFF));
        if (len < expected) throw new Exception("Respons tidak lengkap (" + len + "/" + expected + ")");
        if ((r[0] & 0xFF) != slave) throw new Exception("Slave ID tidak cocok");
        if (r[1] != 0x03) throw new Exception("Function code tidak cocok");
        if ((r[2] & 0xFF) != count * 2) throw new Exception("Jumlah byte tidak cocok");
        int crc = crc16(r, expected - 2);
        int rx = (r[expected - 2] & 0xFF) | ((r[expected - 1] & 0xFF) << 8);
        if (crc != rx) throw new Exception("CRC salah");
        int[] v = new int[count];
        for (int i = 0; i < count; i++) {
            v[i] = ((r[3 + i * 2] & 0xFF) << 8) | (r[4 + i * 2] & 0xFF);
        }
        return v;
    }
}

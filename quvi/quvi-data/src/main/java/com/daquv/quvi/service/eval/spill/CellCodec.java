package com.daquv.quvi.service.eval.spill;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * 결과 칸 하나를 디스크에 쓰고 되읽는다 — 되읽은 값은 쓴 값과 같은 타입·같은 값이다.
 *
 * <p>함정: 직렬화할 수 없는 드라이버 객체(Clob 등)는 {@code toString()} 문자열로 남는다. 판정은 그런 값을
 * 어차피 문자열로 견주므로 결과는 같지만, 되읽은 값의 타입은 {@link String} 이다.
 */
final class CellCodec {

    private static final byte NULL = 0;
    private static final byte UTF8 = 1;
    private static final byte UTF16 = 2;
    private static final byte DOUBLE = 3;
    private static final byte FLOAT = 4;
    private static final byte LONG = 5;
    private static final byte INTEGER = 6;
    private static final byte SHORT = 7;
    private static final byte BYTE = 8;
    private static final byte BIG_DECIMAL = 9;
    private static final byte BIG_INTEGER = 10;
    private static final byte BOOLEAN = 11;
    private static final byte TIMESTAMP = 12;
    private static final byte DATE = 13;
    private static final byte TIME = 14;
    private static final byte LOCAL_DATE = 15;
    private static final byte LOCAL_DATE_TIME = 16;
    private static final byte LOCAL_TIME = 17;
    private static final byte OFFSET_DATE_TIME = 18;
    private static final byte BYTES = 19;
    private static final byte SERIALIZED = 20;

    private CellCodec() {
    }

    static void write(DataOutput out, Object v) throws IOException {
        if (v == null) {
            out.writeByte(NULL);
            return;
        }
        // 타입은 정확한 클래스로 가른다 — 하위 클래스(드라이버 전용 Timestamp 등)를 상위 타입으로 쓰면 되읽은 값의
        // toString 이 달라진다. 그런 값은 아래 직렬화로 간다.
        Class<?> c = v.getClass();
        if (c == String.class) {
            writeString(out, (String) v);
        } else if (c == Double.class) {
            out.writeByte(DOUBLE);
            out.writeLong(Double.doubleToRawLongBits((Double) v));
        } else if (c == Long.class) {
            out.writeByte(LONG);
            out.writeLong((Long) v);
        } else if (c == Integer.class) {
            out.writeByte(INTEGER);
            out.writeInt((Integer) v);
        } else if (c == BigDecimal.class) {
            BigDecimal d = (BigDecimal) v;
            out.writeByte(BIG_DECIMAL);
            out.writeInt(d.scale());
            writeBytes(out, d.unscaledValue().toByteArray());
        } else if (c == Float.class) {
            out.writeByte(FLOAT);
            out.writeInt(Float.floatToRawIntBits((Float) v));
        } else if (c == Short.class) {
            out.writeByte(SHORT);
            out.writeShort((Short) v);
        } else if (c == Byte.class) {
            out.writeByte(BYTE);
            out.writeByte((Byte) v);
        } else if (c == BigInteger.class) {
            out.writeByte(BIG_INTEGER);
            writeBytes(out, ((BigInteger) v).toByteArray());
        } else if (c == Boolean.class) {
            out.writeByte(BOOLEAN);
            out.writeBoolean((Boolean) v);
        } else if (c == Timestamp.class) {
            Timestamp t = (Timestamp) v;
            out.writeByte(TIMESTAMP);
            out.writeLong(t.getTime());
            out.writeInt(t.getNanos());
        } else if (c == Date.class) {
            out.writeByte(DATE);
            out.writeLong(((Date) v).getTime());
        } else if (c == Time.class) {
            out.writeByte(TIME);
            out.writeLong(((Time) v).getTime());
        } else if (c == LocalDate.class) {
            out.writeByte(LOCAL_DATE);
            out.writeLong(((LocalDate) v).toEpochDay());
        } else if (c == LocalDateTime.class) {
            LocalDateTime t = (LocalDateTime) v;
            out.writeByte(LOCAL_DATE_TIME);
            out.writeLong(t.toLocalDate().toEpochDay());
            out.writeLong(t.toLocalTime().toNanoOfDay());
        } else if (c == LocalTime.class) {
            out.writeByte(LOCAL_TIME);
            out.writeLong(((LocalTime) v).toNanoOfDay());
        } else if (c == OffsetDateTime.class) {
            OffsetDateTime t = (OffsetDateTime) v;
            out.writeByte(OFFSET_DATE_TIME);
            out.writeLong(t.toLocalDate().toEpochDay());
            out.writeLong(t.toLocalTime().toNanoOfDay());
            out.writeInt(t.getOffset().getTotalSeconds());
        } else if (c == byte[].class) {
            out.writeByte(BYTES);
            writeBytes(out, (byte[]) v);
        } else if (v instanceof Serializable s) {
            byte[] bytes = serialize(s);
            if (bytes != null) {
                out.writeByte(SERIALIZED);
                writeBytes(out, bytes);
            } else {
                writeString(out, v.toString());
            }
        } else {
            writeString(out, v.toString());
        }
    }

    static Object read(DataInput in) throws IOException {
        byte tag = in.readByte();
        return switch (tag) {
            case NULL -> null;
            case UTF8 -> new String(readBytes(in), StandardCharsets.UTF_8);
            case UTF16 -> readChars(in);
            case DOUBLE -> Double.longBitsToDouble(in.readLong());
            case FLOAT -> Float.intBitsToFloat(in.readInt());
            case LONG -> in.readLong();
            case INTEGER -> in.readInt();
            case SHORT -> in.readShort();
            case BYTE -> in.readByte();
            case BIG_DECIMAL -> {
                int scale = in.readInt();
                yield new BigDecimal(new BigInteger(readBytes(in)), scale);
            }
            case BIG_INTEGER -> new BigInteger(readBytes(in));
            case BOOLEAN -> in.readBoolean();
            case TIMESTAMP -> {
                Timestamp t = new Timestamp(in.readLong());
                t.setNanos(in.readInt());
                yield t;
            }
            case DATE -> new Date(in.readLong());
            case TIME -> new Time(in.readLong());
            case LOCAL_DATE -> LocalDate.ofEpochDay(in.readLong());
            case LOCAL_DATE_TIME -> LocalDateTime.of(LocalDate.ofEpochDay(in.readLong()),
                    LocalTime.ofNanoOfDay(in.readLong()));
            case LOCAL_TIME -> LocalTime.ofNanoOfDay(in.readLong());
            case OFFSET_DATE_TIME -> OffsetDateTime.of(LocalDate.ofEpochDay(in.readLong()),
                    LocalTime.ofNanoOfDay(in.readLong()), ZoneOffset.ofTotalSeconds(in.readInt()));
            case BYTES -> readBytes(in);
            case SERIALIZED -> deserialize(readBytes(in));
            default -> throw new IOException("알 수 없는 칸 tag: " + tag);
        };
    }

    // 인코더는 짝 없는 surrogate 를 대체 문자로 바꿔 값이 달라진다(UTF-16 인코더도) — 그런 문자열만 char 를 그대로
    // 쓴다.
    private static void writeString(DataOutput out, String s) throws IOException {
        if (wellFormed(s)) {
            out.writeByte(UTF8);
            writeBytes(out, s.getBytes(StandardCharsets.UTF_8));
        } else {
            out.writeByte(UTF16);
            out.writeInt(s.length());
            out.writeChars(s);
        }
    }

    private static String readChars(DataInput in) throws IOException {
        char[] chars = new char[in.readInt()];
        for (int i = 0; i < chars.length; i++) chars[i] = in.readChar();
        return new String(chars);
    }

    private static boolean wellFormed(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) return false;
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static void writeBytes(DataOutput out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] readBytes(DataInput in) throws IOException {
        byte[] bytes = new byte[in.readInt()];
        in.readFully(bytes);
        return bytes;
    }

    private static byte[] serialize(Serializable v) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(buf)) {
            oos.writeObject(v);
        } catch (IOException e) {
            // Serializable 을 달았어도 안쪽 필드가 직렬화되지 않으면 여기로 온다 — 문자열로 남긴다.
            return null;
        }
        return buf.toByteArray();
    }

    private static Object deserialize(byte[] bytes) throws IOException {
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return ois.readObject();
        } catch (ClassNotFoundException e) {
            throw new IOException("직렬화한 칸을 되읽지 못했습니다: " + e.getMessage(), e);
        }
    }
}

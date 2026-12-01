package io.catalogx.infrastructure.results;

import java.io.*;
import java.security.*;
import java.util.*;

final class ResultIntegrity {
    private static final int BLOCK = 256 * 1024;
    private static final int HASH_BYTES = 32;

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    static void verify(byte[] expected, byte[] actual) throws IOException {
        if (!MessageDigest.isEqual(expected, actual))
            throw new IOException("Result checksum mismatch");
    }

    static final class Manifest {
        private final MessageDigest digest = sha256();
        private final ByteArrayOutputStream hashes = new ByteArrayOutputStream();
        private int used;

        void append(byte[] data) {
            for (int offset = 0; offset < data.length; ) {
                int size = Math.min(data.length - offset, BLOCK - used);
                digest.update(data, offset, size);
                offset += size;
                used += size;
                if (used == BLOCK) finishBlock();
            }
        }

        private void finishBlock() {
            hashes.writeBytes(digest.digest());
            used = 0;
        }

        byte[] finish() {
            if (used > 0) finishBlock();
            return hashes.toByteArray();
        }
    }

    static InputStream verified(InputStream input, long bytes, byte[] hashes) throws IOException {
        var blocks = new VerifiedBlocks(input, bytes, hashes);
        blocks.advance();
        return blocks;
    }

    static int manifestSize(long bytes) throws IOException {
        if (bytes < 1 || bytes > 1024L * 1024 * 1024) throw new IOException("Invalid result size");
        return (int) (((bytes + BLOCK - 1) / BLOCK) * HASH_BYTES);
    }

    private static final class VerifiedBlocks extends InputStream {
        private final InputStream input;
        private final byte[] hashes;
        private final MessageDigest digest = sha256();
        private final byte[] block = new byte[BLOCK];
        private long remaining;
        private int hashOffset, size, position;

        VerifiedBlocks(InputStream input, long bytes, byte[] hashes) {
            this.input = input;
            this.remaining = bytes;
            this.hashes = hashes;
        }

        private boolean advance() throws IOException {
            if (remaining == 0) return false;
            int expected = (int) Math.min(remaining, BLOCK);
            if (input.readNBytes(block, 0, expected) != expected)
                throw new EOFException("Incomplete result block");
            digest.update(block, 0, expected);
            verify(
                    Arrays.copyOfRange(hashes, hashOffset, hashOffset + HASH_BYTES),
                    digest.digest());
            position = 0;
            size = expected;
            remaining -= expected;
            hashOffset += HASH_BYTES;
            return true;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, target.length);
            if (length == 0) return 0;
            if (position == size && !advance()) return -1;
            int count = Math.min(size - position, length);
            System.arraycopy(block, position, target, offset, count);
            position += count;
            return count;
        }

        @Override
        public int read() throws IOException {
            if (position == size && !advance()) return -1;
            return block[position++] & 0xff;
        }

        @Override
        public void close() throws IOException {
            input.close();
        }
    }
}

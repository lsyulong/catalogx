package io.catalogx.server.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

/** Forwarded addresses are accepted only from explicitly configured proxy networks. */
public final class ClientAddress {
    private final List<Subnet> proxies;

    public ClientAddress(String trustedCidrs) {
        proxies =
                Arrays.stream(trustedCidrs.split(","))
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .map(Subnet::parse)
                        .toList();
    }

    public String resolve(String peer, String forwarded) {
        byte[] address = literal(peer);
        if (address == null || proxies.stream().noneMatch(proxy -> proxy.contains(address)))
            return peer;
        byte[] client = literal(forwarded);
        if (client == null) return peer;
        try {
            return InetAddress.getByAddress(client).getHostAddress();
        } catch (UnknownHostException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static byte[] literal(String value) {
        if (value == null || value.length() > 45 || !value.matches("[0-9a-fA-F:.]+")) return null;
        if (!value.contains(":")) {
            String[] pieces = value.split("\\.", -1);
            if (pieces.length != 4) return null;
            for (String piece : pieces) {
                if (piece.isEmpty()
                        || piece.length() > 3
                        || !piece.matches("[0-9]+")
                        || Integer.parseInt(piece) > 255) return null;
            }
        }
        try {
            return InetAddress.getByName(value).getAddress();
        } catch (UnknownHostException error) {
            return null;
        }
    }

    private record Subnet(byte[] address, int bits) {
        static Subnet parse(String text) {
            String[] parts = text.split("/", -1);
            byte[] address = literal(parts[0]);
            if (address == null || parts.length > 2)
                throw new IllegalArgumentException("Invalid trusted proxy CIDR");
            int bits = parts.length == 2 ? Integer.parseInt(parts[1]) : address.length * 8;
            if (bits < 1 || bits > address.length * 8)
                throw new IllegalArgumentException("Invalid trusted proxy prefix");
            return new Subnet(address, bits);
        }

        boolean contains(byte[] candidate) {
            if (candidate.length != address.length) return false;
            for (int index = 0; index < bits; index++) {
                int mask = 1 << (7 - index % 8);
                if ((address[index / 8] & mask) != (candidate[index / 8] & mask)) return false;
            }
            return true;
        }
    }
}

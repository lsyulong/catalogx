package io.catalogx.core.assets;

import java.util.List;

public record PageSlice<T>(List<T> items, long total, int page, int size) {
    public PageSlice {
        items = List.copyOf(items);
    }
}

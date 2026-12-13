package com.prism.routing;

import java.util.List;

/**
 * Where a request will go: the alias/model it resolved to (also the cache scope) and the
 * ordered chain of upstream targets (primary first, then fallbacks).
 */
public record ResolvedRoute(String resolvedName, List<ModelTarget> chain) {

    public ResolvedRoute {
        chain = List.copyOf(chain);
    }
}

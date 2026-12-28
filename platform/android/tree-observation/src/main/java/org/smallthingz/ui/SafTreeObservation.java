// SPDX-License-Identifier: Apache-2.0
package org.smallthingz.ui;

import android.net.Uri;
import android.provider.DocumentsContract;

/** Tree identity in a supplied URI, not evidence of a persisted grant. */
public final class SafTreeObservation {
    private final Uri uri;
    private final String authority;
    private final String treeId;

    private SafTreeObservation(Uri uri, String authority, String treeId) {
        this.uri = uri;
        this.authority = authority;
        this.treeId = treeId;
    }

    /** Observe a non-null result. The caller owns its cancellation and failure messages. */
    public static SafTreeObservation observe(Uri uri, String invalidProvider, String missingTreeId) {
        if (!"content".equals(uri.getScheme())) throw new IllegalArgumentException(invalidProvider);
        String authority = uri.getAuthority();
        if (blank(authority) || !DocumentsContract.isTreeUri(uri)) {
            throw new IllegalArgumentException(invalidProvider);
        }
        String id = DocumentsContract.getTreeDocumentId(uri);
        if (id.isEmpty()) throw new IllegalArgumentException(missingTreeId);
        return new SafTreeObservation(uri, authority, id);
    }

    /** Keep the original spelling; two literals can describe the same tree. */
    public String literal() {
        return uri.toString();
    }

    public boolean sameTree(SafTreeObservation other) {
        return authority.equals(other.authority) && treeId.equals(other.treeId);
    }

    private static boolean blank(String value) {
        if (value == null) return true;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) return false;
        }
        return true;
    }
}

// SPDX-License-Identifier: Apache-2.0
package org.smallthingz.ui;

import android.net.Uri;
import android.provider.DocumentsContract;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** Identity observation is not persisted permission or provider access. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35}, manifest = Config.NONE)
public final class SafTreeObservationTest {
    private static SafTreeObservation observe(Uri uri) {
        return SafTreeObservation.observe(uri, "invalid provider", "missing tree");
    }

    @Test public void originalLiteralAndDocumentAliasHaveSameTreeIdentity() {
        Uri literal = DocumentsContract.buildTreeDocumentUri("org.example.documents", "primary:Folder A");
        Uri alias = DocumentsContract.buildDocumentUriUsingTree(literal, "primary:Folder A/child");
        assertNotEquals(literal.toString(), alias.toString());
        SafTreeObservation root = observe(literal);
        SafTreeObservation child = observe(alias);
        assertEquals(literal.toString(), root.literal());
        assertEquals(alias.toString(), child.literal());
        assertTrue(root.sameTree(child));
        assertTrue(child.sameTree(root));
    }

    @Test public void authorityAndTreeIdMustBothMatch() {
        SafTreeObservation old = observe(DocumentsContract.buildTreeDocumentUri("org.example.documents", "root:one"));
        assertFalse(old.sameTree(observe(DocumentsContract.buildTreeDocumentUri("org.other.documents", "root:one"))));
        assertFalse(old.sameTree(observe(DocumentsContract.buildTreeDocumentUri("org.example.documents", "root:two"))));
        assertTrue(old.sameTree(observe(DocumentsContract.buildTreeDocumentUri("org.example.documents", "root:one"))));
    }

    @Test public void nonContentOrNonTreeUrisAreRejected() {
        for (Uri uri : new Uri[] {
            Uri.parse("file:///folder"),
            Uri.parse("content:///tree/root"),
            DocumentsContract.buildDocumentUri("org.example.documents", "root:one")
        }) {
            try {
                observe(uri);
                fail("Expected invalid provider for " + uri.getScheme());
            } catch (IllegalArgumentException expected) {
                assertEquals("invalid provider", expected.getMessage());
            }
        }
    }
}

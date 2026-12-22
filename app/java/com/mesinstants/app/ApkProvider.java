package com.mesinstants.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Fournit l'APK téléchargé à l'installateur Android sous forme d'URI content://
 * (les URI file:// sont interdites depuis Android 7).
 */
public class ApkProvider extends ContentProvider {

    public static final String AUTHORITY = "com.mesinstants.app.apk";
    public static final Uri CONTENT_URI = Uri.parse("content://" + AUTHORITY + "/update.apk");
    public static final String MIME = "application/vnd.android.package-archive";

    private static volatile File apkFile;

    static void setApkFile(File f) {
        apkFile = f;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = apkFile;
        if (f == null || !f.exists()) return null;
        if (projection == null) {
            projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        }
        String[] cols = new String[projection.length];
        Object[] vals = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            String col = projection[i];
            cols[i] = col;
            if (OpenableColumns.DISPLAY_NAME.equals(col)) vals[i] = "MesInstants-update.apk";
            else if (OpenableColumns.SIZE.equals(col)) vals[i] = f.length();
            else vals[i] = null;
        }
        MatrixCursor c = new MatrixCursor(cols, 1);
        c.addRow(vals);
        return c;
    }

    @Override
    public String getType(Uri uri) {
        return MIME;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = apkFile;
        if (f == null || !f.exists()) throw new FileNotFoundException("APK introuvable");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }
}

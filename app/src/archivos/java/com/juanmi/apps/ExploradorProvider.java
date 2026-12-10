package com.juanmi.apps;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;

/** Mis Archivos: deja abrir o compartir cualquier archivo del móvil con otras apps (solo con permiso concedido para esa dirección). */
public class ExploradorProvider extends ContentProvider {

    static Uri uriDe(android.content.Context c, File f) {
        String id = Base64.encodeToString(f.getAbsolutePath().getBytes(java.nio.charset.StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".explorador").appendPath("f").appendPath(id).appendPath(f.getName()).build();
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        try {
            java.util.List<String> s = uri.getPathSegments();
            String ruta = new String(Base64.decode(s.get(1), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), java.nio.charset.StandardCharsets.UTF_8);
            File f = new File(ruta).getCanonicalFile();
            if (!f.getPath().startsWith("/storage/") && !f.getPath().startsWith("/sdcard") && !f.getPath().startsWith("/mnt/")) throw new FileNotFoundException();
            if (!f.isFile()) throw new FileNotFoundException();
            return f;
        } catch (FileNotFoundException e) { throw e; } catch (Exception e) { throw new FileNotFoundException(); }
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String n = uri.getLastPathSegment();
        String ext = n != null && n.contains(".") ? n.substring(n.lastIndexOf('.') + 1).toLowerCase() : "";
        String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return t != null ? t : "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        try {
            File f = fileFor(uri);
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        } catch (FileNotFoundException e) { return null; }
    }

    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}

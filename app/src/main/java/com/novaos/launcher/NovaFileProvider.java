package com.novaos.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Read-only content provider for the two directories NOVA is allowed to read without a broad
 * storage permission: its internal files and its app-specific external files. Shared folders
 * are never exposed; the Files tool uses ACTION_OPEN_DOCUMENT for those.
 */
public final class NovaFileProvider extends ContentProvider {
    static final String ROOT_INTERNAL = "files";
    static final String ROOT_EXTERNAL = "external";

    static Uri uriFor(Context context, File file) {
        if (context == null || file == null) return null;
        try {
            String path = file.getCanonicalPath();
            String root;
            String relative;
            File internal = context.getFilesDir();
            File external = context.getExternalFilesDir(null);
            if (internal != null && isInside(path, internal.getCanonicalPath())) {
                root = ROOT_INTERNAL;
                relative = relative(path, internal.getCanonicalPath());
            } else if (external != null && isInside(path, external.getCanonicalPath())) {
                root = ROOT_EXTERNAL;
                relative = relative(path, external.getCanonicalPath());
            } else {
                return null;
            }
            if (relative.isEmpty()) return null;
            return new Uri.Builder()
                    .scheme("content")
                    .authority(context.getPackageName() + ".files")
                    .appendPath(root)
                    .appendPath(relative)
                    .build();
        } catch (IOException ignored) {
            return null;
        }
    }

    static String mimeOf(File file) {
        if (file == null) return "application/octet-stream";
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String extension = name.substring(dot + 1).toLowerCase(java.util.Locale.US);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            if (mime != null) return mime;
        }
        return "application/octet-stream";
    }

    private static boolean isInside(String path, String root) {
        return path.startsWith(root + File.separator) && !path.equals(root);
    }

    private static String relative(String path, String root) {
        return path.substring(root.length() + 1);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (uri == null) throw new FileNotFoundException("No file");
        Context context = getContext();
        if (context == null) throw new FileNotFoundException("No context");
        if (mode != null && !mode.startsWith("r")) {
            throw new FileNotFoundException("NOVA file access is read-only");
        }
        String path = uri.getPath();
        if (path == null || path.length() < 2) throw new FileNotFoundException("No path");
        String[] parts = path.substring(1).split("/", 3);
        if (parts.length < 2) throw new FileNotFoundException("No path");
        String rootName = parts[0];
        String relative = parts.length == 3 ? parts[1] + "/" + parts[2] : parts[1];
        File root;
        if (ROOT_INTERNAL.equals(rootName)) {
            root = context.getFilesDir();
        } else if (ROOT_EXTERNAL.equals(rootName)) {
            root = context.getExternalFilesDir(null);
        } else {
            throw new FileNotFoundException("Unknown root");
        }
        if (root == null) throw new FileNotFoundException("Storage unavailable");
        try {
            File rootFile = root.getCanonicalFile();
            File target = new File(rootFile, relative).getCanonicalFile();
            if (!isInside(target.getPath(), rootFile.getPath())) {
                throw new FileNotFoundException("Outside app storage");
            }
            if (!target.isFile()) throw new FileNotFoundException("Not a file");
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException ex) {
            throw new FileNotFoundException(ex.getMessage());
        }
    }

    @Override
    public String getType(Uri uri) {
        String path = uri == null ? null : uri.getPath();
        if (path == null) return "application/octet-stream";
        return mimeOf(new File(path));
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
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
}

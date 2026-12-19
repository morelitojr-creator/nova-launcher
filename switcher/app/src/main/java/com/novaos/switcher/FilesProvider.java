package com.novaos.switcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Read-only access to this app's files dir (downloaded test APKs), for the installer. */
public final class FilesProvider extends ContentProvider {

    static Uri uriFor(Context context, File file) {
        if (context == null || file == null) return null;
        try {
            String path = file.getCanonicalPath();
            File root = context.getFilesDir();
            if (root == null) return null;
            String rootPath = root.getCanonicalPath();
            if (!path.startsWith(rootPath + File.separator)) return null;
            String relative = path.substring(rootPath.length() + 1);
            if (relative.isEmpty()) return null;
            return new Uri.Builder()
                    .scheme("content")
                    .authority(context.getPackageName() + ".files")
                    .appendPath(relative)
                    .build();
        } catch (IOException ignored) {
            return null;
        }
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
            throw new FileNotFoundException("Read-only");
        }
        String path = uri.getPath();
        if (path == null || path.length() < 2) throw new FileNotFoundException("No path");
        String relative = path.substring(1);
        File root = context.getFilesDir();
        if (root == null) throw new FileNotFoundException("Storage unavailable");
        try {
            File rootFile = root.getCanonicalFile();
            File target = new File(rootFile, relative).getCanonicalFile();
            if (!target.getPath().startsWith(rootFile.getPath() + File.separator)) {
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
        return "application/vnd.android.package-archive";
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

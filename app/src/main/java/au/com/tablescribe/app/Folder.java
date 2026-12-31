package au.com.tablescribe.app;

import java.io.IOException;
import java.util.List;

/** Text files under one root folder. Paths are relative and separated by '/'. */
interface Folder {
    /** The file's contents, or null if there is no such file. */
    String read(String path) throws IOException;

    /** Creates or replaces a file, creating parent folders as needed. */
    void write(String path, String text) throws IOException;

    /** Names of the entries in a folder; empty if it does not exist. */
    List<String> list(String path) throws IOException;

    /** Deletes a file or a folder with its contents. Does nothing if it does not exist. */
    void delete(String path) throws IOException;
}

package prplegoo.regions.persistence;

import java.util.HashMap;

import snake2d.util.file.FilePutter;

/**
 * SOS GSG MP: Region rework's replacement of Region rework's Jackson writer, with the same API (RegionsPersistence
 * calls it unchanged). The data is encoded by {@link RegionsSaveFormat}, format version first, and written into the
 * game's save as one block of bytes, as Region rework wrote its JSON.
 */
public class FilePutterApi implements IFileSave {
    private final HashMap<String, Object> dataToWrite = new HashMap<>();

    @Override
    public void put(String key, Object data) {
        dataToWrite.put(key, data);
    }

    public void onGameSaved(FilePutter filePutter) {
        if (filePutter == null) {
            return;
        }
        filePutter.bsE(RegionsSaveFormat.encode(dataToWrite));
    }
}

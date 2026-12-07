package prplegoo.regions.persistence;

import java.io.IOException;
import java.util.Map;

import snake2d.util.file.FileGetter;

/**
 * SOS GSG MP: Region rework's replacement of Region rework's Jackson reader, with the same API (RegionsPersistence
 * calls it unchanged). It reads what {@link FilePutterApi} wrote; data not in the save reads as null, which Region
 * rework's systems take as "start empty". A save it can't read stops the load with the reason.
 */
public class FileGetterApi implements IFileLoad {
    private Map<String, Object> loadedData = Map.of();

    @Override
    public <T> T get(IDataPersistence<T> dataPersistence) {
        return dataPersistence.getDataClass().cast(loadedData.get(dataPersistence.getKey()));
    }

    public void onGameLoaded(FileGetter fileGetter) throws IOException {
        if (fileGetter == null) {
            return;
        }
        int length = fileGetter.i();
        if (length < 0) {
            throw new IOException("SOSGSGMP-RR: bad length " + length + " of the Region rework save data");
        }
        byte[] bytes = new byte[length];
        fileGetter.bs(bytes);
        loadedData = RegionsSaveFormat.decode(bytes);
    }
}

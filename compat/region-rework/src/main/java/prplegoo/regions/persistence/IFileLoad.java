package prplegoo.regions.persistence;

// Region rework's interface (MIT, vendor/LICENSE-RegionRework), kept as it is.
public interface IFileLoad{
    <T> T get(IDataPersistence<T> dataPersistence);
}

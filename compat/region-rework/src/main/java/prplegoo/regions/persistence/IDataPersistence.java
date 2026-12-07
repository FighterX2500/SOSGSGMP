package prplegoo.regions.persistence;

// Region rework's interface (MIT, vendor/LICENSE-RegionRework), kept as it is: its systems implement it.
public interface IDataPersistence<T> {
    String getKey();

    T getData();

    void putData(T data);

    Class<T> getDataClass();
}

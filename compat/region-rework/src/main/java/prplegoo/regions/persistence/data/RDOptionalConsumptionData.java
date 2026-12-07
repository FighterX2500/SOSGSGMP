package prplegoo.regions.persistence.data;

/** Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it. */
public class RDOptionalConsumptionData {
    public boolean[][][] enabled;

    public RDOptionalConsumptionData(boolean[][][] enabled) {
        this.enabled = enabled;
    }
}

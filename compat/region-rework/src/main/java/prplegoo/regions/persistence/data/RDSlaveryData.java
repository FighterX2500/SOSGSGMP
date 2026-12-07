package prplegoo.regions.persistence.data;

/**
 * Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it.
 * SOS GSG MP: Region rework keeps the slave choices as {@code selected[region][race]}, not Region rework's map of maps,
 * so nothing reads them in a map's order or boxes an index.
 */
public class RDSlaveryData {
    public boolean[][] selected;
    public double[][] slaveDelivery;

    public RDSlaveryData(boolean[][] selected, double[][] slaveDelivery) {
        this.selected = selected;
        this.slaveDelivery = slaveDelivery;
    }
}

package prplegoo.regions.persistence.data;

/**
 * Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it.
 * SOS GSG MP: Region rework keeps the register (where each resource's search for logistics capacity goes on) per human:
 * {@code register[human slice][resource]}.
 */
public class RDLogisticsData {
    public int[][] electedResources;
    public double[][] logisticsCapacity;
    public int[][] register;

    public RDLogisticsData(int[][] electedResources, double[][] logisticsCapacity, int[][] register) {
        this.electedResources = electedResources;
        this.logisticsCapacity = logisticsCapacity;
        this.register = register;
    }
}

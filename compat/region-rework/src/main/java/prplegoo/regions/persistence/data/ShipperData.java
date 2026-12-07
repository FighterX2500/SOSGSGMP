package prplegoo.regions.persistence.data;

/** Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it. */
public class ShipperData {
    public double[] since;
    public double[][] resources;
    public int[][] slaves;

    public ShipperData(double[] since, double[][] resources, int[][] slaves) {
        this.since = since;
        this.resources = resources;
        this.slaves = slaves;
    }
}

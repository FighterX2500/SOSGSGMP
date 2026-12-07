package prplegoo.regions.persistence.data;

/** Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it. */
public class RDDeficitData {
    public double[] newDeficits;
    public int[] deficits;
    public int[] oldDeficits;
    public int[] supplies;
    public int[] unresolvedDeficits;
    public double since;

    public RDDeficitData(double[] newDeficits, int[] deficits, int[] oldDeficits, int[] supplies, int[] unresolvedDeficits, double since) {
        this.newDeficits = newDeficits;
        this.deficits = deficits;
        this.oldDeficits = oldDeficits;
        this.supplies = supplies;
        this.unresolvedDeficits = unresolvedDeficits;
        this.since = since;
    }
}

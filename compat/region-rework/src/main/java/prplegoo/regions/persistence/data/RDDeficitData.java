package prplegoo.regions.persistence.data;

/**
 * Region rework's deficits (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it.
 * SOS GSG MP: Region rework keeps them per human: the first index of each array is the human's slice
 * ({@code sosdet.ext.Humans.index}), the second the resource. {@code received} is every supply the human's city sent
 * that the world took, in total (the city subtracts what it sent and the world hasn't taken yet).
 */
public class RDDeficitData {
    public double[][] newDeficits;
    public int[][] deficits;
    public int[][] oldDeficits;
    public int[][] supplies;
    public int[][] unresolvedDeficits;
    public double[] since;
    public long[][] received;

    public RDDeficitData(double[][] newDeficits, int[][] deficits, int[][] oldDeficits, int[][] supplies, int[][] unresolvedDeficits,
            double[] since, long[][] received) {
        this.newDeficits = newDeficits;
        this.deficits = deficits;
        this.oldDeficits = oldDeficits;
        this.supplies = supplies;
        this.unresolvedDeficits = unresolvedDeficits;
        this.since = since;
        this.received = received;
    }
}

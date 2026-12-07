package prplegoo.regions.persistence.data;

/** Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it. */
public class RDUpgradesData {
    public int[][] levels;

    public RDUpgradesData(int[][] levels) {
        this.levels = levels;
    }
}

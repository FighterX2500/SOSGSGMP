package prplegoo.regions.persistence.data;

/** Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it. */
public class RDRecipeData {
    public byte[][][] enabledRecipeIndex;

    public RDRecipeData(byte[][][] enabledRecipeIndex) {
        this.enabledRecipeIndex = enabledRecipeIndex;
    }
}

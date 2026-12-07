
package prplegoo.regions.api;

import game.boosting.BSourceInfo;
import game.boosting.BValue;
import game.boosting.BoosterValue;

public class RecipeBoosterValue extends BoosterValue {
    private final int buildingIndex;
    public int getBuildingIndex() { return this.buildingIndex; }
    private final int recipeIndex;
    public int getRecipeIndex() { return this.recipeIndex; }

    public RecipeBoosterValue(BValue v, BSourceInfo info, double to, boolean isMul, int buildingIndex, int recipeIndex) {
        super(v, info, to, isMul);

        this.buildingIndex = buildingIndex;
        this.recipeIndex = recipeIndex;
    }
}

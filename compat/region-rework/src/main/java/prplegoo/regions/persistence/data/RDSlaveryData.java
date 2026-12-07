package prplegoo.regions.persistence.data;

import java.util.HashMap;

/** Region rework's save data (MIT, vendor/LICENSE-RegionRework), without Lombok and Jackson; RegionsSaveFormat writes it. */
public class RDSlaveryData {
    public HashMap<Integer, HashMap<Integer, Boolean>> data;
    public double[][] slaveDelivery;

    public RDSlaveryData(HashMap<Integer, HashMap<Integer, Boolean>> data, double[][] slaveDelivery) {
        this.data = data;
        this.slaveDelivery = slaveDelivery;
    }
}

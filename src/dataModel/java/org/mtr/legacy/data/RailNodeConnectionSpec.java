package org.mtr.legacy.data;

import org.mtr.core.data.TransportMode;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class RailNodeConnectionSpec {

	long node_pos;

	double h_1;

	double k_1;

	double h_2;

	double k_2;

	double r_1;

	double r_2;

	double t_start_1;

	double t_end_1;

	double t_start_2;

	double t_end_2;

	long y_start;

	long y_end;

	boolean reverse_t_1;

	boolean is_straight_1;

	boolean reverse_t_2;

	boolean is_straight_2;

	String rail_type;

	TransportMode transportMode;

	String model_key;

	boolean is_secondary_dir;

	double vertical_curve_radius;
}

package me.thanhtnt2.tickrust.mixin.compat.pipes;

import de.devin.pipesnphysics.engine.solve.NetworkSolver;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

// string target decouples build from pipesnphysics jar version
@Mixin(targets = "de.devin.pipesnphysics.engine.solve.NetworkSolver", remap = false)
public abstract class NetworkSolverMixin {
    @Inject(
            method = "solve(Ljava/util/List;Ljava/util/List;DD)Lde/devin/pipesnphysics/engine/solve/NetworkSolver$Result;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$rustSolveNetwork(
            List<NetworkSolver.NodeSpec> nodes,
            List<NetworkSolver.BranchSpec> branches,
            double dt,
            double gravity,
            CallbackInfoReturnable<NetworkSolver.Result> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_PIPESNPHYSICS_RUST)) {
            return;
        }
        NetworkSolver.Result result = PipesSolverBridge.trySolveNetworkRust(nodes, branches, dt, gravity);
        if (result != null) {
            cir.setReturnValue(result);
        }
    }

    @Inject(method = "gaussianSolve([[D[D)[D", at = @At("HEAD"), cancellable = true)
    private static void tickrust$rustGaussianSolve(double[][] a, double[] b, CallbackInfoReturnable<double[]> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_PIPESNPHYSICS_RUST)) {
            return;
        }
        double[] x = PipesSolverBridge.trySolveGaussianRust(a, b);
        if (x != null) {
            cir.setReturnValue(x);
        }
    }
}

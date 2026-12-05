# Physics references

* [PrismarineJS/prismarine-physics](https://github.com/PrismarineJS/prismarine-physics/tree/1667e81126f6bc372510b8a60d429948c7cdfe4e), MIT. Adapted legacy land movement, friction, jump impulse, Y-X-Z collision resolution and dual step-up candidates into SurvivorTickPhysics. License bundled in META-INF/manhunt-ai.
* [ParkourCalculatorMod](https://github.com/Leg0shii/ParkourCalculatorMod), reference for a future 1.12.2 vanilla-oracle comparison; not integrated.
* [Ghast](https://github.com/Crefax/ghast), MIT option, pinned at b1daf692f2b05bc57e7d28f9b448f78b9fe442ce. Adapted legacy water acceleration and drag, ladder limits, open hatch recognition, landing/contact effects and float constants into Java. MIT notice bundled.
* Existing Baritone/Automatone adaptations remain attributed separately.

The tick model is not a full reproduction of Forge player travel: potion effects, modded physics, fluids, climbing and block-specific callbacks still need differential tests. No new runtime dependency is introduced.

* [Mineflayer Pathfinder](https://github.com/PrismarineJS/mineflayer-pathfinder/tree/0eb15c14c441df8a93501430ff42c2130cc11ec9), MIT. Bounded closed-loop movement trials and live braking, adapted without a client/protocol runtime. License bundled.
* ParkourCalculatorMod is GPL-3.0; only its independently documented simulation architecture is considered, not copied into the existing distribution.

Per-agent movement speed, jump boost, levitation and depth strider are captured on the server thread and included in immutable navigation snapshots. Live movement remains Minecraft's own player physics; no ghost entity is ticked inside the production world. The simulator still omits arbitrary Forge callbacks, fluid currents and exact client/vehicle state.

Expanded Ghast-style parkour candidates to higher/lower landings (including long downward gaps), with per-transition simulated feasibility instead of assuming they are possible. Added legacy fluid decay/current approximation and live takeoff verification with the actual bot momentum. ParkourCalculator's idea of using the game as the final oracle is implemented independently: server Minecraft still performs real movement, and dangerous takeoff candidates are rechecked on live loaded geometry. This is not a copy of the GPL simulator.

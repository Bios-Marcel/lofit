package lofit

internal fun LiftMotion.cues() =
    when (this) {
        LiftMotion.ROMANIAN_DEADLIFT ->
            listOf(
                "Set up" to
                    "Stand hip-width apart, bar at your thighs. Brace your trunk and soften your knees.",
                "Hinge" to
                    "Push your hips back. Keep your arms straight and the bar close to your legs. Stop at a hamstring stretch, before your back rounds.",
                "Stand tall" to "Drive your hips forward. Finish upright without leaning back.",
            )
        LiftMotion.BARBELL_SQUAT ->
            listOf(
                "Set up" to
                    "Rest the bar on your upper traps, clear of your neck. Stand shoulder-width apart, toes slightly out.",
                "Lower" to
                    "Brace and bend your hips and knees together. Track knees over toes. Keep your heels down and spine steady.",
                "Drive up" to
                    "Press through your whole foot. Raise hips and chest together, bar over midfoot.",
            )
        LiftMotion.BENCH_PRESS ->
            listOf(
                "Set up" to
                    "Lie back with your feet planted. Draw your shoulders back and grip the bar just outside shoulder width.",
                "Lower" to
                    "Bring the bar down to your lower chest. Keep your wrists over your elbows.",
                "Press" to
                    "Push the bar up and slightly back over your shoulders. Keep your hips on the bench.",
            )
        LiftMotion.BULGARIAN_SPLIT_SQUAT ->
            listOf(
                "Set up" to
                    "Rest the top of your rear foot on the bench. Hold a dumbbell at each side.",
                "Lower" to
                    "Bend your front knee and lower your rear knee toward the floor. Keep the front heel planted.",
                "Stand" to "Push through the front foot to rise. Switch legs after the set.",
            )
        LiftMotion.COSSACK_SQUAT ->
            listOf(
                "Set up" to
                    "Stand wide with your toes turned out. Hold the dumbbell close to your chest.",
                "Shift" to
                    "Sit back toward one heel as that knee bends. Keep the other leg long and let its toes lift.",
                "Return" to "Push through the bent leg to stand tall. Repeat on the other side.",
            )
        LiftMotion.DEADLIFT ->
            listOf(
                "Set up" to
                    "Stand over the bar with your feet hip-width apart. Grip just outside your legs.",
                "Pull" to
                    "Brace, take up the slack and push the floor away. Keep the bar close as your knees straighten.",
                "Return" to
                    "Stand tall, then send your hips back. Bend your knees once the bar clears them.",
            )
        LiftMotion.OVERHEAD_PRESS ->
            listOf(
                "Set up" to
                    "Start at your upper chest with wrists stacked over elbows. Brace and squeeze your glutes.",
                "Press" to
                    "Move your chin back slightly. Keep the bar close as it clears your face.",
                "Finish" to
                    "Bring your head through and stack the bar over your shoulders. Reverse the path to lower.",
            )
        LiftMotion.BARBELL_ROW ->
            listOf(
                "Hinge" to
                    "Soften your knees. Push your hips back and let the bar hang beneath your shoulders.",
                "Row" to
                    "Pull the bar straight up to your lower ribs. Keep your torso angle steady.",
                "Lower" to "Straighten your arms under control. Hold the hinge between reps.",
            )
        LiftMotion.PULL_UP ->
            listOf(
                "Hang" to
                    "Take an overhand grip just outside shoulder width. Let your legs settle.",
                "Pull" to
                    "Draw your shoulder blades down. Lift your chest and pull your elbows toward your ribs until your chin clears the bar.",
                "Lower" to "Reach a controlled hang with arms long. Pause before the next rep.",
            )
        LiftMotion.SWING ->
            listOf(
                "Hike" to "Hinge and guide the bell high between your thighs. Keep your arms long.",
                "Swing" to
                    "Drive your hips forward. Let the bell float to chest height as you stand tall.",
                "Return" to "Wait for the bell to fall close to you before sending your hips back.",
            )
        LiftMotion.PUSH_UP ->
            listOf(
                "Set up" to "Place hands just outside your shoulders. Brace from heels to head.",
                "Lower" to
                    "Bend your elbows back at an angle and bring your chest toward the floor.",
                "Press" to "Push the floor away so your chest and hips rise together.",
            )
        LiftMotion.HIP_THRUST ->
            listOf(
                "Set up" to
                    "Rest your upper back against the bench. Center the bar across your hip crease and plant your feet.",
                "Lift" to
                    "Press through your feet and raise your hips. Keep your chin tucked and ribs down.",
                "Finish" to
                    "Line up shoulders, hips and knees, then lower your hips under control.",
            )
        LiftMotion.FRONT_SQUAT ->
            listOf(
                "Rack" to "Rest the bar across your front shoulders. Point your elbows forward.",
                "Squat" to
                    "Sit between your feet. Keep your elbows high and knees tracking over your toes.",
                "Rise" to "Drive through the whole foot. Keep the bar balanced over midfoot.",
            )
        LiftMotion.DUMBBELL_ROW ->
            listOf(
                "Set up" to
                    "Support one hand and knee on a bench. Plant your other foot and let the weight hang.",
                "Row" to "Draw your elbow toward your hip. Keep your chest facing the floor.",
                "Return" to "Lower to a long arm without twisting. Switch sides after the set.",
            )
        LiftMotion.REVERSE_LUNGE ->
            listOf(
                "Step back" to
                    "Hold the weights at your sides. Step back onto the ball of one foot.",
                "Lower" to
                    "Bend both knees and keep your front foot flat as the rear knee approaches the floor.",
                "Stand" to
                    "Push through your front foot and bring your feet together. Repeat on the other side.",
            )
        LiftMotion.AB_ROLLER ->
            listOf(
                "Set up" to
                    "Kneel with both hands on the handles. Brace your middle and squeeze your glutes.",
                "Roll out" to
                    "Move shoulders and hips forward together. Stop before your lower back starts to sag.",
                "Return" to "Pull the wheel back toward your knees while keeping your ribs down.",
            )
        LiftMotion.SUMO_DEADLIFT ->
            listOf(
                "Set up" to
                    "Take a wide stance with toes turned out. Reach between your knees to grip the bar.",
                "Pull" to
                    "Press your feet into the floor and keep your knees in line with your toes.",
                "Finish" to
                    "Bring your hips through to stand tall. Lower the bar close to your legs.",
            )
        LiftMotion.DUMBBELL_BENCH ->
            listOf(
                "Set up" to "Lie back with feet planted and a dumbbell over each shoulder.",
                "Lower" to
                    "Bring both weights down beside your chest. Keep each wrist over its elbow.",
                "Press" to
                    "Press the weights up and slightly inward together. Keep your hips on the bench.",
            )
        LiftMotion.GOBLET_SQUAT ->
            listOf(
                "Set up" to
                    "Hold one end of a dumbbell close to your chest. Turn your toes slightly out.",
                "Squat" to "Sit between your heels. Keep the weight close and your feet flat.",
                "Stand" to "Push through the floor and lift your hips and chest together.",
            )
        LiftMotion.SINGLE_LEG_DEADLIFT ->
            listOf(
                "Balance" to
                    "Stand on one leg with a soft knee. Hold the bell in the opposite hand.",
                "Hinge" to
                    "Reach your free heel back as your chest tips forward. Keep both hip bones facing down.",
                "Stand" to
                    "Press through your planted foot and bring your hips forward. Switch sides after the set.",
            )
        LiftMotion.HANGING_LEG_RAISE ->
            listOf(
                "Hang" to
                    "Grip the bar overhead with straight arms. Settle any swing before lifting.",
                "Raise" to
                    "Lift both legs together toward hip height. Curl your pelvis up gently as the legs rise.",
                "Lower" to "Lower slowly to a still hang. Keep your arms long throughout.",
            )
        LiftMotion.TRAP_BAR_DEADLIFT ->
            listOf(
                "Set up" to
                    "Stand in the center of the frame. Bend at your knees and hips to take both handles.",
                "Lift" to "Brace and push the floor away. Keep the handles level as you rise.",
                "Return" to
                    "Stand tall, then bend your hips and knees to set both sides down together.",
            )
        LiftMotion.DIPS ->
            listOf(
                "Support" to "Press down into the bars with shoulders away from your ears.",
                "Lower" to
                    "Bend your elbows back. Keep your torso fairly upright and use a comfortable depth.",
                "Press" to
                    "Press the bars down until your arms are straight. Keep your legs quiet.",
            )
        LiftMotion.STEP_UP ->
            listOf(
                "Set up" to "Hold a weight at each side. Plant the whole lead foot on the step.",
                "Rise" to "Push through the lead foot and keep your trailing foot light.",
                "Lower" to
                    "Bend the lead knee slowly until your back foot touches down. Switch sides after the set.",
            )
        LiftMotion.DEAD_BUG ->
            listOf(
                "Set up" to
                    "Lie on your back. Reach up and bring knees over hips with shins level.",
                "Reach" to
                    "Exhale as you extend one leg and the opposite arm. Shorten the reach if your back lifts.",
                "Return" to
                    "Bring both limbs back over your body. Alternate sides while keeping your hips level.",
            )
        LiftMotion.GOOD_MORNING ->
            listOf(
                "Set up" to "Rest the bar on your upper back. Soften your knees and brace.",
                "Hinge" to
                    "Send your hips back with your spine steady. Keep the bar balanced over your feet.",
                "Stand" to "Stop at a hamstring stretch and press your hips forward to rise.",
            )
        LiftMotion.SCAPULAR_PULL_UP ->
            listOf(
                "Hang" to "Take an overhand grip and begin in a still hang with arms long.",
                "Lift" to
                    "Keep your elbows straight and draw your shoulders away from your ears. Rise just a few centimeters.",
                "Release" to "Let your shoulders rise again slowly. Keep your legs still.",
            )
        LiftMotion.SERRATUS_PUSH_UP ->
            listOf(
                "Set up" to "Start in a high plank with hands under shoulders and elbows straight.",
                "Sink" to
                    "Allow your chest to settle slightly as your shoulder blades come together.",
                "Reach" to
                    "Press the floor away until your shoulder blades spread. Keep your elbows straight.",
            )
        LiftMotion.PLANK ->
            listOf(
                "Set up" to "Place elbows beneath shoulders and rest on forearms and toes.",
                "Hold" to
                    "Press your forearms down and reach through your heels. Keep your hips in line with your trunk.",
                "Breathe" to
                    "Keep breathing while holding that line. End the hold when your hips start to sag.",
            )
        LiftMotion.LATERAL_LUNGE ->
            listOf(
                "Step" to "Take a wide step to one side with toes pointing slightly out.",
                "Sit back" to
                    "Bend the stepping knee and send your hips back. Keep the other leg long and both feet planted.",
                "Return" to
                    "Push through the bent leg to bring your feet back together. Alternate sides.",
            )
        LiftMotion.RENEGADE_ROW ->
            listOf(
                "Set up" to
                    "Take a high plank on stable, flat-sided dumbbells. Widen your feet for balance.",
                "Row" to
                    "Press one hand down as you pull the other weight toward your hip. Keep your hips square.",
                "Switch" to
                    "Set the weight down gently. Transfer your weight and repeat on the other side.",
            )
        LiftMotion.FARMER_CARRY ->
            listOf(
                "Set up" to
                    "Stand tall with a weight at each side and your hands centered on the handles.",
                "Walk" to "Take short, even steps. Keep your ribs over your hips and look ahead.",
                "Control" to
                    "Keep the weights quiet at your sides. Stop walking before setting them down.",
            )
        LiftMotion.TURKISH_GET_UP ->
            listOf(
                "Roll" to
                    "Start on your back with one arm reaching straight up. Bend the same-side knee and roll onto the opposite elbow, then hand.",
                "Sweep" to
                    "Keep the weight above the shoulder. Lift your hips and sweep the straight leg underneath to kneel.",
                "Stand" to
                    "Rise from the lunge. Reverse each step slowly, pausing at each change of support.",
            )
        LiftMotion.CLEAN ->
            listOf(
                "Pull" to
                    "Start with the bar over midfoot. Push through the floor and keep the bar close past your knees.",
                "Receive" to
                    "Extend your hips, then move under the bar. Drive your elbows forward as the bar settles on your shoulders.",
                "Stand" to
                    "Keep your elbows high as you stand. Reset the bar on the floor before pulling again.",
            )
        LiftMotion.MUSCLE_UP ->
            listOf(
                "Swing" to
                    "Hang behind the bar with straight arms and legs. Swing forward in one long line.",
                "Pull" to
                    "At the front of the swing, tuck your knees and pull the bar toward your lower chest.",
                "Transition" to
                    "Lean your chest over the bar and bring both elbows back together. Extend your legs out in front.",
                "Press" to
                    "Press down to straighten your arms. Lower under control to a full hang.",
            )
        LiftMotion.PISTOL_SQUAT ->
            listOf(
                "Balance" to "Stand on one foot. Reach your arms and free leg forward.",
                "Lower" to
                    "Sit down on the standing leg. Keep your heel planted and knee in line with your toes.",
                "Rise" to
                    "Push through the whole foot and keep your free leg lifted. Switch sides after the set.",
            )
        LiftMotion.NORDIC_CURL ->
            listOf(
                "Set up" to
                    "Kneel on padding with your ankles secured. Line up knees, hips and shoulders.",
                "Lean" to
                    "Lower from the knees while keeping your hips extended. Use only the range you can control.",
                "Return" to
                    "Pull back with your hamstrings. Use your hands for assistance if needed.",
            )
        LiftMotion.KETTLEBELL_CLEAN ->
            listOf(
                "Hike" to "Hold the bell in one hand. Hinge and guide it between your legs.",
                "Clean" to
                    "Drive your hips forward. Keep your elbow close and slide your hand through the handle.",
                "Rack" to
                    "Let the bell settle against your forearm at shoulder height. Guide it back into the hinge.",
            )
        LiftMotion.HANDSTAND_PUSH_UP ->
            listOf(
                "Balance" to
                    "Begin in a stable handstand with fingers spread. Press tall through your shoulders.",
                "Lower" to
                    "Keep your elbows over your wrists as you lower your head just beyond your fingertips.",
                "Press" to
                    "Push through your palms before your head touches down. Finish in a tall handstand.",
            )
        LiftMotion.ARCHER_PUSH_UP ->
            listOf(
                "Set up" to "Place your hands wide apart. Brace from shoulders to heels.",
                "Shift" to
                    "Bring your chest toward one hand as that elbow bends. Keep the other arm long and hips square.",
                "Press" to "Push back to center. Repeat on the other side.",
            )
        LiftMotion.L_SIT ->
            listOf(
                "Support" to
                    "Grip the parallel handles. Press down through straight arms and lift your hips.",
                "Extend" to
                    "Draw your knees up. Shift your hips slightly behind your hands as you extend both legs together.",
                "Hold" to
                    "Keep your shoulders down and heels near hip height. Tuck your knees to finish.",
            )
    }

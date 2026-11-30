// SPDX-FileCopyrightText: 2026 ChenIME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.bar

import com.osfans.trime.ime.bar.UnrollButtonStateMachine.BooleanKey.UnrolledCandidatesEmpty
import com.osfans.trime.ime.bar.UnrollButtonStateMachine.State.ClickToAttachWindow
import com.osfans.trime.ime.bar.UnrollButtonStateMachine.State.ClickToDetachWindow
import com.osfans.trime.ime.bar.UnrollButtonStateMachine.State.Hidden
import com.osfans.trime.ime.bar.UnrollButtonStateMachine.TransitionEvent.UnrolledCandidatesAttached
import com.osfans.trime.ime.bar.UnrollButtonStateMachine.TransitionEvent.UnrolledCandidatesDetached
import com.osfans.trime.ime.bar.UnrollButtonStateMachine.TransitionEvent.UnrolledCandidatesUpdated
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

class UnrollButtonStateMachineTest :
    BehaviorSpec({
        given("the compact bar still has candidates") {
            then("closing the expanded panel restores the expand button") {
                unrolledCandidatesEmpty(compactItemCount = 5, compactTotal = 5) shouldBe false
                unrolledCandidatesEmpty(compactItemCount = 16, compactTotal = -1) shouldBe false

                val machine = UnrollButtonStateMachine.new {}
                machine.push(UnrolledCandidatesUpdated, UnrolledCandidatesEmpty to false)
                machine.currentState shouldBe ClickToAttachWindow
                machine.push(UnrolledCandidatesAttached)
                machine.currentState shouldBe ClickToDetachWindow
                machine.push(UnrolledCandidatesDetached, UnrolledCandidatesEmpty to false)
                machine.currentState shouldBe ClickToAttachWindow
            }
        }

        given("the composition is empty") {
            then("closing the expanded panel hides the expand button") {
                unrolledCandidatesEmpty(compactItemCount = 0, compactTotal = 0) shouldBe true
                unrolledCandidatesEmpty(compactItemCount = 0, compactTotal = -1) shouldBe true

                val machine = UnrollButtonStateMachine.new {}
                machine.push(UnrolledCandidatesUpdated, UnrolledCandidatesEmpty to false)
                machine.push(UnrolledCandidatesAttached)
                machine.push(UnrolledCandidatesDetached, UnrolledCandidatesEmpty to true)
                machine.currentState shouldBe Hidden
            }
        }
    })

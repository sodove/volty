package ru.sodovaya.volty.presentation.vehicle

import ru.sodovaya.volty.domain.model.capabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.presentation.common.bmsTypeLabel
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.composer_issue_ambiguous_gateway
import volty.composeapp.generated.resources.composer_issue_blank_address
import volty.composeapp.generated.resources.composer_issue_conflicting_kinds
import volty.composeapp.generated.resources.composer_issue_controller_geometry_mismatch
import volty.composeapp.generated.resources.composer_issue_controller_geometry_unconfigured
import volty.composeapp.generated.resources.composer_issue_duplicate_can_id
import volty.composeapp.generated.resources.composer_issue_duplicate_pack
import volty.composeapp.generated.resources.composer_issue_hostless_vesc_bms
import volty.composeapp.generated.resources.composer_issue_no_decoder
import volty.composeapp.generated.resources.composer_issue_phantom_gateway
import volty.composeapp.generated.resources.composer_issue_unroutable_gateway
import volty.composeapp.generated.resources.vehicle_field_alias_group
import volty.composeapp.generated.resources.vehicle_field_alias_group_caption
import volty.composeapp.generated.resources.vehicle_field_bms_type
import volty.composeapp.generated.resources.vehicle_field_can_id
import volty.composeapp.generated.resources.vehicle_battery_series
import volty.composeapp.generated.resources.vehicle_battery_series_learned
import volty.composeapp.generated.resources.vehicle_field_controller_type
import volty.composeapp.generated.resources.vehicle_field_derived_battery
import volty.composeapp.generated.resources.vehicle_field_derived_battery_caption
import volty.composeapp.generated.resources.vehicle_field_gear_ratio
import volty.composeapp.generated.resources.vehicle_field_link
import volty.composeapp.generated.resources.vehicle_field_link_same_as
import volty.composeapp.generated.resources.vehicle_field_pole_pairs
import volty.composeapp.generated.resources.vehicle_field_source_label
import volty.composeapp.generated.resources.vehicle_field_wheel_diameter
import volty.composeapp.generated.resources.vehicle_source_advanced
import volty.composeapp.generated.resources.vehicle_source_controller
import volty.composeapp.generated.resources.vehicle_source_move_down
import volty.composeapp.generated.resources.vehicle_source_move_up
import volty.composeapp.generated.resources.vehicle_source_pack
import volty.composeapp.generated.resources.vehicle_source_remove

/**
 * The composer's per-source cards (G2 Task 3): one card per controller and one
 * per battery pack.
 *
 * **A renderer, and deliberately nothing more** — the same rule
 * `VehicleAlertsScreen` states, and the reason it matters here is that Compose
 * is not unit-testable in this repo. Every judgement a card appears to make has
 * already been made where a test can reach it: what may be removed
 * ([VehicleEditComponent.State.canRemoveSource]), what is wrong with a source
 * and which card must say so ([issuesBySource]), what a cleared motor box means
 * ([MotorDraft]), which links exist ([VehicleDraft.linkAddresses]), and what a
 * controller's derived-battery switch is currently resolved to
 * ([VehicleDraft.resolvedDerivedBattery]). What is left here is layout, wording
 * and colour.
 *
 * ### Why `canId`, the link and the alias sit behind a disclosure
 *
 * `G §3`'s first flow is *scan, pick, "Controller", done* — one or two taps. The
 * fields that make the product owner's two-uBox-plus-two-ANT scooter describable
 * are meaningless on that vehicle: a lone controller has no bus to hold a CAN
 * id, no second source to share a link with, and no pack to be aliased to. They
 * are therefore collapsed by default, and the card opens itself (never closes
 * itself) as soon as the source has something wrong with it — because every
 * issue but one is fixed by editing a field behind that disclosure.
 */

// ---------------------------------------------------------------------------
// Cards
// ---------------------------------------------------------------------------

@Composable
internal fun ControllerSourceCard(
    draft: ControllerDraft,
    index: Int,
    count: Int,
    issues: List<ComposerIssue>,
    derivedBattery: Boolean,
    canRemove: Boolean,
    linkAddresses: List<String>,
    component: VehicleEditComponent
) {
    SourceCard(
        title = "${stringResource(Res.string.vehicle_source_controller)} ${index + 1}",
        index = index,
        count = count,
        canRemove = canRemove,
        issues = issues,
        onMove = component::onMoveController,
        onRemove = { component.onRemoveController(draft.key) },
        advanced = {
            LinkField(
                address = draft.address,
                linkAddresses = linkAddresses,
                onAddressChanged = { component.onControllerAddressChanged(draft.key, it) }
            )
            if (draft.showsCanId) IntField(
                stringResource(Res.string.vehicle_field_can_id),
                draft.canId
            ) { component.onControllerCanIdChanged(draft.key, it) }
        }
    ) {
        // Type: auto-detected by the picker (`G §4`, `G §7`), editable here
        // because detection is a hint and a misdetected device must still be
        // describable.
        TypeChips(
            label = stringResource(Res.string.vehicle_field_controller_type),
            options = ControllerType.entries,
            selected = draft.controllerType,
            text = { it.label },
            onSelect = { component.onControllerTypeChanged(draft.key, it) }
        )
        LabelField(draft.label) { component.onControllerLabelChanged(draft.key, it) }

        // `G §6`. Shown resolved — the rule's answer until the rider overrides
        // it, theirs afterwards — and not hidden behind Advanced, because on a
        // controller-only vehicle it is the switch that decides whether the
        // rider sees a battery at all.
        SwitchRow(
            label = stringResource(Res.string.vehicle_field_derived_battery),
            subtitle = stringResource(Res.string.vehicle_field_derived_battery_caption),
            checked = derivedBattery,
            onChange = { component.onControllerDerivedBatteryChanged(draft.key, it) }
        )
    }
}

/**
 * One controller's wheel and motor geometry (the "Wheel and motor" page).
 * Per controller: two motors on one vehicle are two different wheels, so these can never be one
 * shared set of numbers.
 */
@Composable
internal fun ControllerMotorCard(
    draft: ControllerDraft,
    index: Int,
    component: VehicleEditComponent
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "${stringResource(Res.string.vehicle_source_controller)} ${index + 1}" +
                draft.label.takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty(),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (draft.controllerType.capabilities.needsPolePairs) IntField(
            stringResource(Res.string.vehicle_field_pole_pairs),
            draft.motor.polePairs
        ) { component.onControllerPolePairsChanged(draft.key, it) }
        IntField(
            stringResource(Res.string.vehicle_field_wheel_diameter),
            draft.motor.wheelDiameterMm
        ) { component.onControllerWheelDiameterChanged(draft.key, it) }
        FloatField(
            stringResource(Res.string.vehicle_field_gear_ratio),
            draft.motor.gearRatio
        ) { component.onControllerGearRatioChanged(draft.key, it) }
    }
}

/**
 * The series count for a battery a controller provides (`Controller.derivedCellCount`): typed
 * value first; when it is empty and the live link has proven one, that one is named as
 * "determined by the wheel" under the field. A typed value outranks the learned one.
 */
@Composable
internal fun DerivedSeriesRow(
    draft: ControllerDraft,
    index: Int,
    learnedCellCount: Int?,
    component: VehicleEditComponent
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "${stringResource(Res.string.vehicle_source_controller)} ${index + 1}" +
                draft.label.takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty(),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        IntField(stringResource(Res.string.vehicle_battery_series), draft.derivedCellCount) {
            component.onControllerDerivedCellCountChanged(draft.key, it)
        }
        if (draft.derivedCellCount == null && learnedCellCount != null) {
            Caption(stringResource(Res.string.vehicle_battery_series_learned, learnedCellCount))
        }
    }
}

@Composable
internal fun PackSourceCard(
    draft: PackDraft,
    index: Int,
    count: Int,
    issues: List<ComposerIssue>,
    canRemove: Boolean,
    linkAddresses: List<String>,
    /** Every OTHER pack in the draft, in draft order, with its 1-based number. */
    otherPacks: List<Pair<Int, PackDraft>>,
    /** What the live link proved about S; shown under an empty S field of the first pack. */
    learnedCellCount: Int?,
    component: VehicleEditComponent
) {
    SourceCard(
        title = "${stringResource(Res.string.vehicle_source_pack)} ${index + 1}",
        index = index,
        count = count,
        canRemove = canRemove,
        issues = issues,
        onMove = component::onMovePack,
        onRemove = { component.onRemovePack(draft.key) },
        advanced = {
            LinkField(
                address = draft.address,
                linkAddresses = linkAddresses,
                onAddressChanged = { component.onPackAddressChanged(draft.key, it) }
            )
            IntField(
                stringResource(Res.string.vehicle_field_can_id),
                draft.canId
            ) { component.onPackCanIdChanged(draft.key, it) }
            // `G §5` / `01-linking §4`, filled in by Task 4: this battery and
            // another one are the SAME physical pack reached two ways.
            AliasGroupField(draft, otherPacks, component)
        }
    ) {
        TypeChips(
            label = stringResource(Res.string.vehicle_field_bms_type),
            options = BmsType.entries,
            selected = draft.bmsType,
            text = { bmsTypeLabel(it) },
            onSelect = { component.onPackTypeChanged(draft.key, it) }
        )
        LabelField(draft.label) { component.onPackLabelChanged(draft.key, it) }

        // Editable again (Task 3): a wheel with no smart BMS sends no cell
        // frames at all, so `KableBmsRepository.maybePersistCellCount`'s
        // auto-fill can never derive this count, and that is exactly the wheel
        // that cannot show a rail voltage any other way. `onPackCellCountChanged`
        // marks the pack `cellCountEdited`, which is what stops this typed value
        // from being reverted by a stale load-time snapshot on save. It is NOT
        // a guard against the auto-fill overwriting a typed value later while
        // the connection stays open: `lastPersistedCellCount` de-dupes by
        // (vehicle, count) and is never reset, so a rider's conflicting save
        // sticks until the wheel reports a genuinely DIFFERENT count (or the
        // app process restarts) — not merely until the next confirmed sample
        // (`PackDraft` KDoc).
        //
        // The label itself is deliberately BMS-neutral, not "needed for a
        // wheel with no BMS": this same card renders for every `BmsType`,
        // including a smart-BMS Begode and every non-Begode pack, where the
        // auto-fill already supplies the count and typing it is optional —
        // `PackDraft` has no field that tells this composable which case it
        // is looking at (`BmsType.BEGODE` alone does not distinguish a wheel
        // WITH a smart BMS from one without), so a claim of necessity here
        // would be wrong on every card except the one it was written for.
        IntField(
            stringResource(Res.string.vehicle_battery_series),
            draft.cellCount
        ) { component.onPackCellCountChanged(draft.key, it) }
        if (index == 0 && draft.cellCount == null && learnedCellCount != null) {
            Caption(stringResource(Res.string.vehicle_battery_series_learned, learnedCellCount))
        }
    }
}

// ---------------------------------------------------------------------------
// The card scaffold
// ---------------------------------------------------------------------------

/**
 * Header (name, reorder, remove) → the issues this source has → the always-open
 * body → the **Advanced** toggle → the fields it discloses.
 *
 * The toggle sits **above** what it discloses, not below it: a disclosure
 * rendered under its own content makes the fields appear above the rider's
 * finger and push the button down, and on the auto-open path they would simply
 * materialise with no header over them at all.
 *
 * Reorder is two buttons rather than a drag handle: reordering renumbers the
 * saved indices (`VehicleDraft.toControllers`), so it is a rare, deliberate act
 * — and a drag gesture on a form that already scrolls vertically is the kind of
 * thing that needs a device to get right, which this repo cannot test.
 *
 * The three header buttons are **omitted, not disabled**, when they could do
 * nothing: reorder needs a second source in this list, and removal needs a
 * second source anywhere ([VehicleEditComponent.State.canRemoveSource] — the
 * component refuses it either way, so this is presentation). A one-controller
 * vehicle would otherwise carry three dead buttons on the only card it has,
 * which is the one place `G §3`'s first flow looked busier than it is.
 */
@Composable
private fun SourceCard(
    title: String,
    index: Int,
    count: Int,
    canRemove: Boolean,
    issues: List<ComposerIssue>,
    onMove: (Int, Int) -> Unit,
    onRemove: () -> Unit,
    advanced: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    var showAdvanced by remember { mutableStateOf(false) }
    val hasIssue = issues.isNotEmpty()
    // Opens itself when something is wrong and never closes itself again: all
    // but one issue kind is fixed by a field down there, and a rider who has
    // opened it deliberately must not have it shut under them by an unrelated
    // edit elsewhere on the form.
    LaunchedEffect(hasIssue) { if (hasIssue) showAdvanced = true }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (count > 1) {
                TextButton(onClick = { onMove(index, index - 1) }, enabled = index > 0) {
                    Text(stringResource(Res.string.vehicle_source_move_up), fontSize = 11.sp)
                }
                TextButton(onClick = { onMove(index, index + 1) }, enabled = index < count - 1) {
                    Text(stringResource(Res.string.vehicle_source_move_down), fontSize = 11.sp)
                }
            }
            if (canRemove) {
                TextButton(onClick = onRemove) {
                    Text(
                        stringResource(Res.string.vehicle_source_remove),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        issues.forEach { issue ->
            Text(
                text = composerIssueText(issue),
                fontSize = 11.sp,
                color = if (issue.blocking) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        content()

        TextButton(onClick = { showAdvanced = !showAdvanced }) {
            Text(
                text = stringResource(Res.string.vehicle_source_advanced) + if (showAdvanced) " ▴" else " ▾",
                fontSize = 11.sp
            )
        }
        if (showAdvanced) advanced()
    }
}

/**
 * The rider-facing sentence for a [ComposerIssue]. Wording only — whether it
 * blocks the save, and which card it lands on, are both decided in
 * `VehicleComposer.kt`.
 */
@Composable
internal fun composerIssueText(issue: ComposerIssue): String = when (issue) {
    is ComposerIssue.ConflictingKinds -> stringResource(Res.string.composer_issue_conflicting_kinds)
    is ComposerIssue.DuplicateCanId -> stringResource(Res.string.composer_issue_duplicate_can_id, issue.canId)
    is ComposerIssue.AmbiguousGatewaySource -> stringResource(Res.string.composer_issue_ambiguous_gateway)
    is ComposerIssue.BlankAddress -> stringResource(Res.string.composer_issue_blank_address)
    is ComposerIssue.NoControllerDecoder ->
        stringResource(Res.string.composer_issue_no_decoder, issue.controllerType.label)
    is ComposerIssue.HostlessVescBms -> stringResource(Res.string.composer_issue_hostless_vesc_bms)
    is ComposerIssue.UnroutableGateway -> stringResource(Res.string.composer_issue_unroutable_gateway)
    is ComposerIssue.DuplicatePack -> stringResource(Res.string.composer_issue_duplicate_pack)
    // Deliberately a QUESTION and not a diagnosis. We have not measured what
    // this rider's head unit answers to `GET_VALUES`, and a head unit that
    // really is a motor controller is a legitimate build — so the sentence asks
    // whether it drives a motor and says what to do if it does not, rather than
    // telling them their hardware is wrong.
    is ComposerIssue.PhantomGatewayController -> stringResource(Res.string.composer_issue_phantom_gateway)
    is ComposerIssue.ControllerGeometryUnconfigured ->
        stringResource(Res.string.composer_issue_controller_geometry_unconfigured)
    is ComposerIssue.ControllerGeometryMismatch -> stringResource(
        Res.string.composer_issue_controller_geometry_mismatch,
        issue.controllerDiameterMm,
        issue.enteredDiameterMm
    )
}

// ---------------------------------------------------------------------------
// Small shared fields
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> TypeChips(
    label: String,
    options: List<T>,
    selected: T,
    text: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Caption(label)
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(text(option), fontSize = 12.sp) }
            )
        }
    }
}

@Composable
private fun LabelField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(stringResource(Res.string.vehicle_field_source_label)) },
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * A source's BLE link — typed, or picked in one tap from the links this vehicle
 * already has.
 *
 * The chip row is what "hosted" (`G §4`) looks like once you admit a vehicle can
 * have more than one link: a battery behind the head unit is one that shares the
 * head unit's address, and so is a slave uBox. A boolean could not have said
 * *which* source hosts it, and would not have applied to the controller at all.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkField(address: String, linkAddresses: List<String>, onAddressChanged: (String) -> Unit) {
    OutlinedTextField(
        value = address,
        onValueChange = onAddressChanged,
        singleLine = true,
        label = { Text(stringResource(Res.string.vehicle_field_link)) },
        modifier = Modifier.fillMaxWidth()
    )
    if (linkAddresses.isNotEmpty()) {
        Caption(stringResource(Res.string.vehicle_field_link_same_as))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            linkAddresses.forEach { candidate ->
                FilterChip(
                    selected = candidate == address,
                    onClick = { onAddressChanged(candidate) },
                    label = { Text(candidate, fontSize = 11.sp) }
                )
            }
        }
    }
}

/**
 * "This battery and that one are the same physical pack."
 *
 * A chip per other pack, because that is what the rider actually knows — *which*
 * battery it is the same as — and because the stored `aliasGroup` is an opaque
 * id no rider should ever see or type. Tapping a chip calls
 * [VehicleEditComponent.onGroupPacks]; tapping the grouped one again ungroups.
 * A vehicle with one pack shows nothing at all: there is nothing to be the same
 * as, and an empty control here reads as a broken one.
 *
 * The group's *members* are named rather than its id, so two packs in one group
 * describe each other symmetrically and a third pack joining reads the same way.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AliasGroupField(
    draft: PackDraft,
    otherPacks: List<Pair<Int, PackDraft>>,
    component: VehicleEditComponent
) {
    if (otherPacks.isEmpty()) return
    Caption(stringResource(Res.string.vehicle_field_alias_group))
    Caption(stringResource(Res.string.vehicle_field_alias_group_caption))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        otherPacks.forEach { (number, other) ->
            val grouped = draft.aliasGroup != null && draft.aliasGroup == other.aliasGroup
            FilterChip(
                selected = grouped,
                onClick = {
                    if (grouped) component.onUngroupPack(draft.key)
                    else component.onGroupPacks(draft.key, other.key)
                },
                label = {
                    Text(
                        "${stringResource(Res.string.vehicle_source_pack)} $number",
                        fontSize = 11.sp
                    )
                }
            )
        }
    }
}

@Composable
internal fun SwitchRow(label: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp)
            Caption(subtitle)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun ReadOnlyRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun Caption(text: String) {
    Text(text = text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// The numeric fields keep their own text state: rendering straight from the
// parsed component value made intermediate input impossible ("3." reparsed to
// "3.0" mid-typing; any invalid char wiped the field). External value changes
// (the async initial load) still sync in, but only when they disagree with
// what the current text parses to — so in-progress typing is never clobbered.
//
// Which is also why `MotorDraft` keeps a cleared field null instead of
// resolving it to `MotorConfig()`'s default on the spot: the resolved default
// would disagree with the empty text and this sync would type it back in.

@Composable
internal fun FloatField(label: String, value: Float?, onChange: (Float?) -> Unit) {
    var text by remember { mutableStateOf(value?.toString() ?: "") }
    if (value != text.toFloatOrNull()) text = value?.toString() ?: ""
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(it.toFloatOrNull()) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun IntField(label: String, value: Int?, onChange: (Int?) -> Unit) {
    var text by remember { mutableStateOf(value?.toString() ?: "") }
    if (value != text.toIntOrNull()) text = value?.toString() ?: ""
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(it.toIntOrNull()) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

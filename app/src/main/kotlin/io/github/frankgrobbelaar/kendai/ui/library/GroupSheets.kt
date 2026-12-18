package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiField
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSheet
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.SealButton
import io.github.frankgrobbelaar.kendai.ui.kit.SheetTitle
import io.github.frankgrobbelaar.kendai.ui.kit.TickBox
import io.github.frankgrobbelaar.kendai.ui.kit.ruleUnder
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt

/**
 * The sheet or dialog that asks what [asking] is about, with the groups as [state] has them. Each
 * answer is done by [actions], and [onAsk] goes on to the next question, or null when there's none.
 * A question about a group that's gone asks nothing. Done with the books chosen, [onDoneChoosing]
 * stops choosing them. The open group's menu also opens its books' Sort and view ([onSortAndView]).
 */
@Composable
internal fun GroupQuestions(
    asking: Asking,
    state: LibraryUiState,
    actions: OrganiseActions,
    onAsk: (Asking?) -> Unit,
    onDoneChoosing: () -> Unit,
    onSortAndView: () -> Unit = {},
) {
    val done = { onAsk(null) }
    val groups = state.groups
    fun groupOf(id: String) = groups.find { it.group.id == id }?.group
    val sort = {
        done()
        onSortAndView()
    }
    when (asking) {
        is Asking.Menu ->
            groupOf(asking.id)?.let { group ->
                GroupMenu(
                    group = group,
                    onPin = { actions.onPin(group.id, it) },
                    onAsk = onAsk,
                    // Only the open group's books are listed, to be sorted.
                    onSortAndView = sort.takeIf { group.id == state.group?.id },
                )
            }
        is Asking.Rename ->
            groupOf(asking.id)?.let { group ->
                RenameDialog(group, onRename = { actions.onRename(group.id, it) }, onDone = done)
            }
        is Asking.MoveGroup ->
            groupOf(asking.id)?.let { group ->
                MoveGroupSheet(
                    group,
                    groups,
                    onMove = { actions.onMove(group.id, it) },
                    onDone = done,
                )
            }
        is Asking.Delete ->
            groupOf(asking.id)?.let { group ->
                DeleteDialog(
                    group = group,
                    inside = groups.inside(group.id).size,
                    children = groups.filter { it.group.parent == group.id }.map { it.group.name },
                    onDelete = { actions.onDelete(group.id, it) },
                    onDone = done,
                )
            }
        is Asking.NewGroup ->
            NewGroupDialog(
                groups = groups,
                parent = asking.parent,
                onCreate = { name, parent ->
                    actions.onMake(name, parent, asking.forChosen)
                    // Back to the groups ticked, with the new one among them; moving the books
                    // there stops choosing them.
                    onAsk(if (asking.forChosen == ForChosen.Add) Asking.AddChosen else null)
                },
                onCancel = { onAsk(asking.from) },
            )
        Asking.AddChosen -> AddToGroupsSheet(state, actions, onAsk, onDoneChoosing)
        Asking.MoveChosen -> MoveToGroupSheet(state, actions, onAsk)
    }
}

/** What the library is asking about its groups, in a sheet or a dialog over it. */
@Immutable
internal sealed interface Asking {
    /** What to do with the group with [id]: pin, rename, move or delete it. */
    data class Menu(val id: String) : Asking

    /** A new name for the group with [id]. */
    data class Rename(val id: String) : Asking

    /** Which group to move the group with [id] into. */
    data class MoveGroup(val id: String) : Asking

    /** Whether to delete the group with [id], and what to do with the groups in it. */
    data class Delete(val id: String) : Asking

    /**
     * A new group's name, and where it goes: inside [parent], or at the top. Made for the books
     * chosen, it holds them as [forChosen] says.
     */
    data class NewGroup(val parent: String?, val forChosen: ForChosen? = null) : Asking

    /** Which groups the books chosen are in. */
    data object AddChosen : Asking

    /** Which group to move the books chosen into. */
    data object MoveChosen : Asking
}

/** Whether [this] is about the books chosen, so it goes when they're no longer chosen. */
internal val Asking.aboutChosen: Boolean
    get() =
        this == Asking.AddChosen ||
            this == Asking.MoveChosen ||
            (this is Asking.NewGroup && forChosen != null)

/** Keeps what's being asked as the screen turns, or kendai is closed behind its back. */
internal val AskingSaver: Saver<Asking?, List<String>> =
    Saver(
        save = { asking ->
            when (asking) {
                is Asking.Menu -> listOf(MENU, asking.id)
                is Asking.Rename -> listOf(RENAME, asking.id)
                is Asking.MoveGroup -> listOf(MOVE_GROUP, asking.id)
                is Asking.Delete -> listOf(DELETE, asking.id)
                is Asking.NewGroup ->
                    listOf(NEW_GROUP, asking.parent.orEmpty(), asking.forChosen?.name.orEmpty())
                Asking.AddChosen -> listOf(ADD_CHOSEN)
                Asking.MoveChosen -> listOf(MOVE_CHOSEN)
                null -> null
            }
        },
        restore = { saved ->
            val id = saved.getOrNull(1).orEmpty()
            when (saved.first()) {
                MENU -> Asking.Menu(id)
                RENAME -> Asking.Rename(id)
                MOVE_GROUP -> Asking.MoveGroup(id)
                DELETE -> Asking.Delete(id)
                NEW_GROUP ->
                    Asking.NewGroup(
                        parent = id.ifEmpty { null },
                        forChosen = saved.getOrNull(2)?.ifEmpty { null }?.let(ForChosen::valueOf),
                    )
                ADD_CHOSEN -> Asking.AddChosen
                MOVE_CHOSEN -> Asking.MoveChosen
                else -> null
            }
        },
    )

private const val MENU = "menu"
private const val RENAME = "rename"
private const val MOVE_GROUP = "move-group"
private const val DELETE = "delete"
private const val NEW_GROUP = "new-group"
private const val ADD_CHOSEN = "add-chosen"
private const val MOVE_CHOSEN = "move-chosen"

/** The sheet a new group for the books chosen was asked for from, or null. */
private val Asking.NewGroup.from: Asking?
    get() =
        when (forChosen) {
            ForChosen.Add -> Asking.AddChosen
            ForChosen.Move -> Asking.MoveChosen
            null -> null
        }

/**
 * What can be done with [group], as on the design's Organise board: pin it to Home, which changes
 * at once, rename it, move it into another group, or delete it; and for the group open, sort and
 * lay out its books ([onSortAndView]).
 */
@Composable
private fun GroupMenu(
    group: GroupItem,
    onPin: (Boolean) -> Unit,
    onAsk: (Asking?) -> Unit,
    onSortAndView: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    KendaiSheet(onDismiss = { onAsk(null) }, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            MenuHeading(group.name, groupDetail(group))
            if (onSortAndView != null) {
                MenuRow(
                    icon = KendaiIcons.Sort,
                    label = stringResource(R.string.sort_and_view),
                    modifier = Modifier.clickable(role = Role.Button, onClick = onSortAndView),
                )
            }
            MenuRow(
                icon = KendaiIcons.Pin,
                label = stringResource(R.string.group_pin),
                detail = stringResource(R.string.group_pin_body),
                modifier =
                    Modifier.toggleable(
                        value = group.pinned,
                        role = Role.Switch,
                        onValueChange = onPin,
                    ),
            ) {
                Switch(
                    checked = group.pinned,
                    onCheckedChange = null,
                    colors =
                        SwitchDefaults.colors(
                            checkedTrackColor = colors.primary,
                            checkedThumbColor = colors.onPrimary,
                            uncheckedTrackColor = colors.surfaceContainerHigh,
                            uncheckedThumbColor = colors.outline,
                            uncheckedBorderColor = colors.outline,
                        ),
                )
            }
            MenuRow(
                icon = KendaiIcons.Rename,
                label = stringResource(R.string.group_rename),
                modifier = Modifier.asking(Asking.Rename(group.id), onAsk),
            )
            MenuRow(
                icon = KendaiIcons.MoveToGroup,
                label = stringResource(R.string.group_move),
                modifier = Modifier.asking(Asking.MoveGroup(group.id), onAsk),
            )
            MenuRow(
                icon = KendaiIcons.Delete,
                label = stringResource(R.string.group_delete),
                detail = stringResource(R.string.group_delete_body),
                warning = true,
                modifier = Modifier.asking(Asking.Delete(group.id), onAsk),
            )
        }
    }
}

/** A tap that asks [question]. */
private fun Modifier.asking(question: Asking, onAsk: (Asking?) -> Unit): Modifier =
    clickable(role = Role.Button) { onAsk(question) }

/** The group or folder a menu is for: its tile, [name] and [detail], above a hairline. */
@Composable
internal fun MenuHeading(name: String, detail: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().ruleUnder().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp)
                .background(colors.surface, WashiCorners.Button)
                .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button),
            contentAlignment = Alignment.Center,
        ) {
            Icon(KendaiIcons.Folder, contentDescription = null, tint = colors.primary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(text = name, style = MaterialTheme.typography.titleLarge)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * One thing to do in a menu: its icon, name and a line on it if it has one, then [trailing]. One
 * that loses something is a [warning], in the seal's colour.
 */
@Composable
internal fun MenuRow(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    warning: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val color =
        if (warning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = if (detail == null) 52.dp else 60.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = color,
                fontWeight = if (warning) FontWeight.SemiBold else null,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing()
    }
}

/** A group's new name, from its old one, all of it chosen so typing replaces it. */
@Composable
private fun RenameDialog(group: GroupItem, onRename: (String) -> Unit, onDone: () -> Unit) {
    val typed = rememberTextFieldState(group.name, TextRange(0, group.name.length))
    val name = typed.text.trim().toString()
    val changed = name.isNotEmpty() && name != group.name
    val save = {
        if (changed) {
            onRename(name)
            onDone()
        }
    }
    KendaiDialog(
        title = stringResource(R.string.group_rename_title),
        onDismiss = onDone,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onDone)
            InkButton(text = stringResource(R.string.save), onClick = save, enabled = changed)
        },
    ) {
        NameField(typed, onDone = save)
    }
}

/**
 * A group's name, ready for typing as it opens; the keyboard's Done does as the dialog's button.
 */
@Composable
private fun NameField(typed: TextFieldState, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    KendaiField(
        label = stringResource(R.string.field_name),
        state = typed,
        modifier = modifier.focusRequester(focus),
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
        onKeyboardAction = { onDone() },
    )
}

/**
 * A new group, as on the design's Organise board: its name, and the group it goes inside, or the
 * top, which starts as [parent]. Choosing another shows them all in the dialog, keeping the name.
 */
@Composable
private fun NewGroupDialog(
    groups: List<GroupLine>,
    parent: String?,
    onCreate: (name: String, parent: String?) -> Unit,
    onCancel: () -> Unit,
) {
    val typed = rememberTextFieldState()
    var inside by rememberSaveable { mutableStateOf(parent) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    // A group that's gone while the dialog was open makes a group at the top.
    val insideGroup = groups.find { it.group.id == inside }?.group
    val name = typed.text.trim().toString()
    val create = { if (name.isNotEmpty()) onCreate(name, insideGroup?.id) }
    val back = { if (choosing) choosing = false else onCancel() }
    KendaiDialog(
        title = stringResource(R.string.groups_new),
        onDismiss = back,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = back)
            if (!choosing) {
                InkButton(
                    text = stringResource(R.string.group_create),
                    onClick = create,
                    enabled = name.isNotEmpty(),
                )
            }
        },
    ) {
        if (choosing) {
            Text(
                text = stringResource(R.string.group_inside),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ParentChoices(
                groups = groups,
                top = groups.count { it.depth == 0 },
                chosen = insideGroup?.id,
                onChoose = {
                    inside = it
                    choosing = false
                },
            )
        } else {
            NameField(typed, onDone = create)
            InsidePicker(
                name = insideGroup?.name ?: stringResource(R.string.group_move_top),
                onClick = { choosing = true },
            )
        }
    }
}

/** Where a new group goes, [name]d, as a field does: a tap chooses another group. */
@Composable
private fun InsidePicker(name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val described = stringResource(R.string.group_inside_described, name)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.group_inside),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(WashiCorners.Button)
                    .background(colors.surfaceContainer)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Button)
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics { contentDescription = described }
                    .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                KendaiIcons.Folder,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Icon(KendaiIcons.Dropdown, contentDescription = null, tint = colors.onSurfaceVariant)
        }
    }
}

/**
 * Where a group can go: the top, which holds [top] groups, or inside one of [groups], the one
 * [chosen] marked. A tap on one chooses it.
 */
@Composable
private fun ParentChoices(
    groups: List<GroupLine>,
    top: Int,
    chosen: String?,
    onChoose: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.selectableGroup()) {
        TopChoice(
            groups = top,
            modifier =
                Modifier.selectable(
                    selected = chosen == null,
                    role = Role.RadioButton,
                    onClick = { onChoose(null) },
                ),
        ) {
            Radio(chosen == null)
        }
        val deepest = groups.deepest
        groups.forEach { line ->
            val selected = line.group.id == chosen
            GroupChoice(
                line = line,
                deepest = deepest,
                modifier =
                    Modifier.selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onChoose(line.group.id) },
                    ),
            ) {
                Radio(selected)
            }
        }
    }
}

@Composable
private fun Radio(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    RadioButton(
        selected = selected,
        onClick = null,
        modifier = modifier,
        colors =
            RadioButtonDefaults.colors(
                selectedColor = colors.primary,
                unselectedColor = colors.onSurfaceVariant,
            ),
    )
}

/** The top of Groups, which holds as many [groups], as a place for a group, then [trailing]. */
@Composable
private fun TopChoice(
    groups: Int,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit,
) {
    FolderRow(
        name = stringResource(R.string.group_move_top),
        detail = pluralStringResource(R.plurals.count_groups, groups, groups),
        modifier = modifier,
        trailing = trailing,
    )
}

/**
 * A group in a list of them all, as on the design's Add to group board: under the group it's in,
 * with a hairline down from that group's tile, then [trailing]. The list's [deepest] group is that
 * many groups down, which sets how far in each one goes ([treeIndent]).
 */
@Composable
private fun GroupChoice(
    line: GroupLine,
    deepest: Int,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    FolderRow(
        name = line.group.name,
        detail = groupDetail(line.group),
        modifier =
            modifier.treeIndent(
                depth = line.depth,
                deepest = deepest,
                rule = MaterialTheme.colorScheme.outlineVariant,
                width = Washi.ruleWidth,
            ),
        trailing = trailing,
    )
}

/**
 * Indents a group [depth] groups down, with a [rule] hairline [width] wide down from the tile of
 * each group it's in. Each group down goes in [TREE_STEP], as on the design's Add to group board,
 * unless that would leave the list's [deepest] group less than [ROW_ROOM], as one four groups down
 * would in a phone's 320 dp row: then each goes in as much less as leaves it that, the same in
 * every row, so every name has room and every hairline stays under its group's tile.
 */
private fun Modifier.treeIndent(depth: Int, deepest: Int, rule: Color, width: Dp): Modifier =
    drawBehind {
        val step = treeStep(deepest, size.width)
        repeat(depth) { level ->
            val start = TREE_LINE.toPx() + step * level
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - start else start
            drawLine(rule, Offset(x, 0f), Offset(x, size.height), width.toPx())
        }
    }
    .layout { row, constraints ->
        val indent = (treeStep(deepest, constraints.maxWidth.toFloat()) * depth).roundToInt()
        val placed = row.measure(constraints.offset(horizontal = -indent))
        layout(placed.width + indent, placed.height) { placed.placeRelative(indent, 0) }
    }

/**
 * How far in, in pixels, each group down goes in a row [rowWidth] pixels wide, where the deepest
 * group is [deepest] groups down: [TREE_STEP], or less, to leave that one [ROW_ROOM].
 */
private fun Density.treeStep(deepest: Int, rowWidth: Float): Float {
    val most = (rowWidth - ROW_ROOM.toPx()).coerceAtLeast(0f)
    return minOf(TREE_STEP.toPx(), most / deepest.coerceAtLeast(1))
}

/** How many groups down the deepest of these is. */
private val List<GroupLine>.deepest: Int
    get() = maxOfOrNull { it.depth } ?: 0

/** Where the hairline down from a group's tile is, and how far in each group down goes. */
private val TREE_LINE = 17.5.dp
private val TREE_STEP = 33.dp

/**
 * The least room a group's row keeps for its tile, its name and what's after it, however deep it
 * is: on a phone, about a dozen letters of its name.
 */
private val ROW_ROOM = 200.dp

/**
 * Which group to move [group] into: the top, or any group but itself and the groups inside it. A
 * tap moves it there.
 */
@Composable
private fun MoveGroupSheet(
    group: GroupItem,
    groups: List<GroupLine>,
    onMove: (String?) -> Unit,
    onDone: () -> Unit,
) {
    val inside = groups.inside(group.id).mapTo(mutableSetOf()) { it.group.id } + group.id
    GroupSheet(
        title = stringResource(R.string.group_move_title, group.name),
        subtitle = groupDetail(group),
        onDismiss = onDone,
    ) {
        ParentChoices(
            groups = groups.filterNot { it.group.id in inside },
            top = groups.count { it.depth == 0 },
            chosen = group.parent,
            onChoose = {
                if (it != group.parent) onMove(it)
                onDone()
            },
        )
    }
}

/**
 * Which groups the books chosen are in, as on the design's Add to group board: each tick puts them
 * all in a group, or takes them out, at once. Done stops choosing them.
 */
@Composable
private fun AddToGroupsSheet(
    state: LibraryUiState,
    actions: OrganiseActions,
    onAsk: (Asking?) -> Unit,
    onDoneChoosing: () -> Unit,
) {
    val books = state.chosen.distinctBy { it.fingerprint }
    GroupSheet(
        title = pluralStringResource(R.plurals.add_to_groups_title, books.size, books.size),
        subtitle = firstAndMore(books),
        onDismiss = { onAsk(null) },
        footer = {
            NewGroupLink(onClick = { onAsk(Asking.NewGroup(state.group?.id, ForChosen.Add)) })
            SheetNote(stringResource(R.string.add_to_groups_note))
            InkButton(
                text = stringResource(R.string.done),
                onClick = {
                    onAsk(null)
                    onDoneChoosing()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        val deepest = state.groups.deepest
        state.groups.forEach { line ->
            val ticked = line.group.id in state.ticked
            GroupChoice(
                line = line,
                deepest = deepest,
                modifier =
                    Modifier.toggleable(
                        value = ticked,
                        role = Role.Checkbox,
                        onValueChange = { actions.onSetChosenIn(line.group.id, it) },
                    ),
            ) {
                TickBox(ticked)
            }
        }
    }
}

/**
 * Which group to move the books chosen into: out of the group open, or out of every group they're
 * in when none is. A tap moves them, and stops choosing them.
 */
@Composable
private fun MoveToGroupSheet(
    state: LibraryUiState,
    actions: OrganiseActions,
    onAsk: (Asking?) -> Unit,
) {
    val books = state.chosen.distinctBy { it.fingerprint }
    // Moving is from the group open, the only place it's offered.
    val from = state.group
    val note = from?.let { stringResource(R.string.move_to_group_note_from, it.name) }
    GroupSheet(
        title = pluralStringResource(R.plurals.move_to_group_title, books.size, books.size),
        subtitle = firstAndMore(books),
        onDismiss = { onAsk(null) },
        footer = {
            NewGroupLink(onClick = { onAsk(Asking.NewGroup(from?.id, ForChosen.Move)) })
            if (note != null) SheetNote(note)
        },
    ) {
        val groups = state.groups.filter { it.group.id != from?.id }
        val deepest = groups.deepest
        groups.forEach { line ->
            GroupChoice(
                line = line,
                deepest = deepest,
                modifier =
                    Modifier.clickable(role = Role.Button) {
                        onAsk(null)
                        actions.onMoveChosenTo(line.group.id)
                    },
            )
        }
    }
}

/**
 * A sheet of groups: its [title], a [subtitle], the [rows], which scroll when there are many, and a
 * [footer] that stays in sight.
 */
@Composable
private fun GroupSheet(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    footer: @Composable ColumnScope.() -> Unit = {},
    rows: @Composable ColumnScope.() -> Unit,
) {
    KendaiSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SheetTitle(title)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                rows()
            }
            footer()
        }
    }
}

@Composable
private fun NewGroupLink(onClick: () -> Unit, modifier: Modifier = Modifier) {
    LinkButton(
        text = stringResource(R.string.groups_new_more),
        onClick = onClick,
        icon = KendaiIcons.Add,
        modifier = modifier,
    )
}

@Composable
private fun SheetNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Under a sheet's title: the one book's title, or the first and how many more. */
@Composable
private fun firstAndMore(books: List<BookItem>): String {
    val first = books.firstOrNull()?.title.orEmpty()
    val more = books.size - 1
    return if (more <= 0) first else pluralStringResource(R.plurals.names_more, more, first, more)
}

/**
 * Deleting [group] asks once, as on the design's Organise board, saying its books stay: when it
 * holds groups, [inside] of them at any depth, whether they go too, or its own [children] move up.
 */
@Composable
private fun DeleteDialog(
    group: GroupItem,
    inside: Int,
    children: List<String>,
    onDelete: (withGroupsInside: Boolean) -> Unit,
    onDone: () -> Unit,
) {
    var withGroupsInside by rememberSaveable { mutableStateOf(false) }
    KendaiDialog(
        title = stringResource(R.string.group_delete_title, group.name),
        onDismiss = onDone,
        buttons = {
            LinkButton(text = stringResource(R.string.cancel), onClick = onDone)
            SealButton(
                text = stringResource(R.string.group_delete),
                onClick = {
                    onDelete(withGroupsInside && inside > 0)
                    onDone()
                },
            )
        },
    ) {
        Text(text = deleteBody(group, inside), style = MaterialTheme.typography.bodyMedium)
        if (inside > 0) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DeleteChoice(
                    label = stringResource(R.string.group_delete_only, group.name),
                    detail = staying(children),
                    selected = !withGroupsInside,
                    onClick = { withGroupsInside = false },
                )
                DeleteChoice(
                    label =
                        pluralStringResource(
                            R.plurals.group_delete_all,
                            inside,
                            group.name,
                            inside,
                        ),
                    selected = withGroupsInside,
                    onClick = { withGroupsInside = true },
                )
            }
        }
    }
}

/** What deleting [group] leaves: the [inside] groups it holds, if any, and its books. */
@Composable
private fun deleteBody(group: GroupItem, inside: Int): String {
    val books = group.count.books
    return if (inside > 0) {
        listOfNotNull(
                pluralStringResource(R.plurals.group_delete_holds, inside, group.name, inside),
                if (books == 0) null
                else pluralStringResource(R.plurals.group_delete_books_in_them, books, books),
            )
            .joinToString(" ")
    } else if (books > 0) {
        pluralStringResource(R.plurals.group_delete_books, books, books)
    } else {
        stringResource(R.string.group_delete_no_books)
    }
}

/** "Starfall Tactics, Hollow Crown and Tidewater stay.": the groups that move up. */
@Composable
private fun staying(children: List<String>): String =
    when (children.size) {
        0 -> ""
        1 -> stringResource(R.string.group_delete_stays, children.single())
        2 ->
            stringResource(
                R.string.group_delete_stay,
                stringResource(R.string.actions_two, children[0], children[1]),
            )
        3 ->
            stringResource(
                R.string.group_delete_stay,
                stringResource(R.string.names_three, children[0], children[1], children[2]),
            )
        else -> {
            val more = children.size - 2
            stringResource(
                R.string.group_delete_stay,
                pluralStringResource(R.plurals.actions_many, more, children[0], children[1], more),
            )
        }
    }

/** One of the ways to delete a group: a radio, what it does, and what that leaves. */
@Composable
private fun DeleteChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(WashiCorners.Button)
                .background(if (selected) colors.primaryContainer else Color.Transparent)
                .border(
                    Washi.ruleWidth,
                    if (selected) colors.primary else colors.outlineVariant,
                    WashiCorners.Button,
                )
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Radio(selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            if (!detail.isNullOrEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

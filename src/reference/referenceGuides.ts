export type ReferenceGuide = {
  id: string;
  title: string;
  content: string;
};

export const REFERENCE_GUIDES: ReferenceGuide[] = [
  {
    id: '01',
    title: 'SALUTE Report Guide',
    content: `# How to Fill a SALUTE Report

**SALUTE** is a simple, clear way to report what you see. It helps your leaders understand quickly what is happening and decide what to do. Use it for any suspicious activity, unknown armed groups, incidents, or anything that seems worth reporting up the chain.

It works the same whether you are a gendarme in CAR, a checkpoint guard in Chad, or anywhere else. It focuses on facts you can see and describe — not on guessing motives or following one country's special procedures.

## The Six Fields (explained in plain language)

**S — Size**
How many people or vehicles did you see?
Give exact numbers when possible, or a clear range.
Example: "6 men and 2 motorcycles" or "about 10–12 people in one pickup truck".
If you cannot count exactly, say "a group of armed men, maybe a squad size".

**A — Activity**
What were they doing when you saw them?
Describe the action in simple words.
Example: "stopping buses and checking papers", "walking along the road in single file", "loading boxes from a house into a vehicle", "digging holes beside the road", "arguing with drivers at a temporary roadblock".

**L — Location**
Where exactly did this happen?
Use landmarks that everyone in your area knows (the big tree, the market, the bridge, the school, the junction with the east road).
Add distance and direction if you can: "3 km north of our checkpoint on the main road to Village X".
If your phone has GPS or the app shows a map, use the coordinates or pin the spot.

**U — Unit / Uniform / Identification**
What did they look like? How could someone else recognize the same group?
- Clothing: civilian clothes, military-style uniform, mixed, specific colors, armbands, head coverings.
- Markings: vehicle color and type, license plate (even partial), flags, badges, painted numbers or symbols on vehicles or clothes.
- If nothing clear, write "unidentified — no uniforms or markings visible".

**T — Time**
When did you see this?
Use local clock time and date as exactly as you can.
Example: "Today at 14:30" or "Yesterday evening just after sunset, around 18:45".
If you do not have a watch, use a clear reference: "during morning prayer call" or "just before the market closed".

**E — Equipment**
What weapons, vehicles, tools, or gear did you see?
Be specific: "AK-style rifles", "one machine gun mounted on the back of a pickup", "no visible weapons", "several large black bags", "radio antennas on the vehicle", "motorcycles with extra fuel cans".

## Quick Example (universal situation)

You are at a checkpoint. At 11:15 this morning you see four men in ordinary clothes arrive on two motorcycles from the north. They have rifles slung on their backs. They stop 200 meters before your position, watch the checkpoint for a few minutes, then turn around and drive back north toward the hills.

**SALUTE Report:**

- **S**: 4 men, 2 motorcycles
- **A**: Stopped and observed the checkpoint from a distance, then turned back north
- **L**: 200 meters north of our checkpoint on the main road, near the old well and the big baobab tree
- **U**: Civilian clothes (no uniforms or badges visible), rifles carried openly
- **T**: Today, 11:15 local time
- **E**: Rifles (long guns), 2 motorcycles (one red, one black, no plates visible)

Send this report as soon as it is safe to do so. Even a short version is better than nothing.

## Tips for Good SALUTE Reports
- Write what you actually saw and heard. Do not add "I think they are..." or guesses.
- Be as specific as you safely can. Numbers and clear locations help most.
- If you only have partial information, still report it — mark what is unknown.
- Send it quickly while details are fresh in your mind.
- You can attach a photo in the app if it is safe and the app allows it.

This format is deliberately simple and universal. It does not copy any one army's special procedures. It works for any checkpoint or patrol that needs to pass clear information upward.`,
  },
  {
    id: '02',
    title: 'LFI Report Guide',
    content: `# How to Fill an LFI Report (Local Field Information)

An **LFI Report** helps build a picture of the local situation over time. Use it to record observations about the field situation in your area — including local security actors (police, gendarmes, militias, armed groups), population behavior, infrastructure, or any noteworthy changes.

This is different from a SALUTE report. SALUTE is mainly for specific incidents or unknown/suspicious activity. LFI is for broader or ongoing observations about the local field situation. Together they give leaders a fuller understanding of the area.

LFI works for any context — a gendarmerie unit in CAR, a checkpoint in Chad, or similar environments. It stays focused on observable facts, not on imported procedures or assumptions.

## The Fields — What Belongs in Each

**Actor / Group**
Who or what group did you observe?
- Name if known (e.g., "National Police", "local self-defense committee", "elements claiming to be from Village Y").
- Or clear description: "men wearing green uniforms with 'Gendarmerie' on the sleeve", "armed civilians with red armbands", "mixed group of soldiers and local youth".
If you do not know, write "unidentified armed group" and describe what you saw.

**Location / Area**
Where are they active, based, or operating?
Use the same clear landmarks as in SALUTE: "at the junction near the school", "patrolling the road between our checkpoint and the river bridge 4 km east", "new temporary post beside the market".
If it covers a wider area, say so: "active in the villages north of the main road".

**Numbers / Strength**
How many people, vehicles, or weapons did you see?
Give numbers or ranges: "12 men in 3 pickups", "one squad on foot with 2 motorcycles", "approximately 20–25 armed men at the new checkpoint".
Include vehicles and heavy weapons if visible.

**Activity / Behavior**
What were they doing and how were they acting?
Describe actions and manner: "manning a checkpoint and checking papers politely", "moving in a convoy of 4 vehicles toward the east", "talking with village elders outside the mosque", "setting up sandbags and a roadblock", "asking local shopkeepers questions about recent travelers".
Note if people seemed cooperative, nervous, or if there was tension.

**Identification / Markings**
How can others recognize the same group later?
- Uniforms or clothing details (colors, writing, patches).
- Vehicle types, colors, license plates (even partial), markings, antennas, or modifications.
- Symbols, flags, armbands, or painted numbers.
- If nothing distinctive, say "no clear markings or uniforms — ordinary civilian clothes with rifles".

**Context / Notes**
Anything else that helps understand the situation?
This is the place for useful extra details:
- How local people reacted (avoided them, greeted them normally, seemed afraid).
- Whether this is new or has happened before.
- Any questions they asked or specific interest they showed.
- Changes since last time you saw this group.
- Time of day, weather, or other conditions if relevant.
Keep it factual: "Shopkeepers closed early after the group passed" not "They are scaring everyone".

## What a Good LFI Report Looks Like

**Good example (clear, useful, factual):**

"Today at 09:20, a group of 8 men in dark green uniforms (no badges visible) arrived in two white Toyota pickups at the crossroads near the big tree 1.5 km north of our position. They set up a temporary checkpoint, stopped motorcycles and small trucks, checked papers briefly, and let most people continue after short questions. One pickup had a machine gun mounted in the back. They spoke with two village men for about 10 minutes. Local traffic slowed but no arguments or incidents seen. They packed up and drove east toward the hills at 10:05. This is the second time this week the same group has appeared here."

This report lets leaders see: numbers, vehicles, behavior, new activity, direction of movement, and that it is repeating.

**Less useful example:**

"Some uniformed guys were checking people on the north road this morning. Everything seemed normal."

Too vague — no numbers, no time, no description of uniforms or vehicles, no sense of whether this is new or routine.

## Tips for Good LFI Reports
- Report both routine and unusual observations. Routine reports help leaders see the "normal" picture so changes stand out later.
- Be consistent: if the same group returns, use the same descriptions so patterns are easy to spot.
- Update previous reports when you see changes ("the group that was at the crossroads yesterday is now wearing armbands").
- Send reports regularly, even when nothing dramatic is happening. A steady flow of LFI reports builds real understanding of the area.
- In the Field Node app, you can save LFI reports and refer back to them when making new ones.

LFI and SALUTE together give a practical, universal way to turn daily observations into usable information without requiring advanced training or foreign doctrine.`,
  },
  {
    id: '03',
    title: 'Reliability Scale A-F',
    content: `# A–F Reliability Scale (Source Evaluation)

When you report information, it helps leaders if you also say how reliable you think the source is. This is especially important when the information comes from someone else (a local contact, another unit, a traveler) rather than something you saw with your own eyes.

The A–F scale is a simple, universal way to rate the **source** of the information. It is used in many places because it is straightforward and does not depend on one country's special system.

Rate the **source**, not the information itself. You can also note separately if the information seems confirmed, possible, or doubtful.

## One Line per Grade

**A — Completely reliable**
This source has a long history of giving correct information every time. There is no reason to doubt them.

**B — Usually reliable**
This source has been correct most of the time in the past. Small mistakes have happened, but overall they are trustworthy.

**C — Fairly reliable**
This source has given good information before, but there are some doubts or we do not have much history with them yet.

**D — Not usually reliable**
This source has often been wrong or we have clear reasons to be cautious about what they say.

**E — Unreliable**
This source has a history of giving false, exaggerated, or bad information. Do not trust reports from this source without strong confirmation from elsewhere.

**F — Cannot be judged**
We do not have enough past information about this source to rate them. This is common with new contacts or one-time sources. Treat the information carefully until it can be checked.

## How to Use It in Reports

- If **you saw it yourself** with your own eyes or heard it directly, you can rate the source as A or B in most cases (you are the source).
- If the information comes from **someone else**, ask yourself: Has this person been right before? Do they have a reason to lie or exaggerate? How well do they know the area?
- In the Field Node app, there is usually a place to select the reliability letter when you create a report.
- You can also write a short note: "Source is local shopkeeper who has given good information twice before (B)" or "Information from a traveler we do not know (F — new source)".

## Important Reminder

Even an "F" source report can be useful if the details can be checked later. The letter just tells leaders how much weight to give it until it is confirmed by other reports or direct observation.

A good habit: When you can, try to confirm important information with a second, independent source before acting on it. But still report what you heard — just rate it honestly.

This scale keeps reporting honest and helps everyone understand the true picture over time.`,
  },
  {
    id: '04',
    title: 'Threat Awareness Observation Prompts',
    content: `# Basic Threat-Awareness Indicators
## Observation Prompts for Checkpoints and Patrols

You do not need special training or equipment to notice important things. The most useful skill is paying attention to what is **normal** for your area and noticing when something is different.

These prompts are designed to help you observe and then report clearly using SALUTE or LFI. They are not instructions on what to do tactically. They are simply things worth writing down and passing upward so leaders can see patterns across many reports.

Use them at checkpoints, on patrol, or while moving through your area. If something on this list stands out, make a quick note and turn it into a report as soon as it is safe.

### Vehicle and Movement Prompts
- Does a vehicle slow down very early or very late before reaching the checkpoint, then suddenly speed up or try to bypass?
- Do vehicles appear at unusual times (very late at night, very early morning) when normal traffic is almost zero?
- Are there vehicles with mismatched license plates, plates from far-away regions, or plates that look recently changed or fake?
- Do you see the same vehicle or motorcycle passing multiple times in a short period without clear reason?
- Are there vehicles carrying loads that seem unusual for the type of vehicle or the normal trade in this area (many boxes in a small car, fuel cans hidden under seats, covered items that smell or make strange sounds)?

### People and Behavior Prompts
- Do passengers in a vehicle or group give stories that do not match each other, or that change when you ask simple follow-up questions?
- Do people avoid eye contact, seem very nervous, have shaking hands, or keep their hands hidden when approached?
- Do travelers have identity documents or papers that look new, have wrong dates, do not match the person's face or age, or have stamps from places that do not fit their stated journey?
- Are there groups of young men traveling together (especially on motorcycles) at times or in numbers that are not normal for market days or normal movement in this area?
- Do local people (shopkeepers, women, elders) suddenly change their normal behavior when certain people or vehicles pass — closing shops early, staying indoors, warning others, or avoiding the road?

### Situational and Pattern Prompts
- Has normal traffic suddenly dropped on a road that is usually busy at this time of day or day of the week?
- Are there new checkpoints, roadblocks, or groups of armed men appearing in places where they have not been before?
- Do strangers (or even familiar faces) ask unusually detailed questions about your checkpoint, your shift times, how many people are here, or what weapons you have?
- Do you see people watching the checkpoint or patrol from a distance (on a hill, from a vehicle parked far back, or from inside a compound) without any normal reason to be there?
- Has a group or vehicle that you reported before returned, but now with different numbers, different markings, or different behavior?

### How to Turn These into Reports
When you notice something, ask yourself the SALUTE or LFI questions and write it down:

- How many? (Size / Numbers)
- What exactly are they doing? (Activity / Behavior)
- Where exactly? (Location — use a landmark + distance if possible)
- What do they look like? (Uniform / Markings / Identification)
- When? (Time)
- What are they carrying? (Equipment)

Even if only one or two prompts apply, report what you saw. Small details from many different observers often reveal bigger patterns when put together at a higher level.

### Final Note
These prompts are deliberately general. They work in any environment because they focus on noticing changes from the local normal, not on copying procedures from any one military tradition. What is "normal" in one village or on one road may be different 50 km away — your local knowledge is the key.

Report facts. Let leaders connect the dots across many reports. Your job at the checkpoint or on patrol is to observe clearly and pass the information upward accurately and on time.`,
  },
  {
    id: '05',
    title: 'Field Node Quickstart',
    content: `# Quick-Start: Using Field Node (Mobile App)

Field Node is a simple phone app designed for quick reporting in the field. It works offline and helps you create clear SALUTE or LFI reports even with limited connectivity. The goal is to turn what you see into useful information that can reach your leaders fast.

## Four Basic Steps

**Step 1: Open the App**
Tap the Field Node icon on your phone.
Make sure you have the latest version if your team shares updates.
The app should open to a simple home screen with options like "New Report", "Saved Reports", "Export", and "Help/Reference".

**Step 2: Start a New Report**
Tap **New Report** (or the large + button).
Choose the report type:
- **SALUTE** — for specific incidents, suspicious activity, unknown groups, or anything that needs immediate attention.
- **LFI** — for observations about local forces, security actors, or the general situation in your area.
The app will show the fields for that report type.

**Step 3: Fill the Fields**
Enter what you actually saw or heard. Use short, clear words.
- Be specific with numbers and locations (use landmarks + distance if you do not have GPS).
- Do not guess or add your opinions — just the facts.
- If the app allows photos and it is safe, attach one or two clear pictures.
- If you cannot fill every field, fill what you can. Partial reports are still valuable.
- Use the Reliability scale (A–F) if the information came from someone else.

**Step 4: Save and Export / Send**
Review your report on the summary screen.
Tap **Save**. The report is now stored on your phone.
If your phone has a connection (mobile data or Wi-Fi), the app may sync or send automatically to your team or central point.
If no connection, tap **Export** and choose how to send it:
- Save as text or PDF file and send by WhatsApp, Bluetooth, USB, or radio.
- Copy the text and paste into a message.
- Print or write it by hand if needed for radio transmission.
Keep a copy on your phone until you know it reached the right person.

## Extra Tips for Daily Use
- Make reports while details are still fresh — even 30 minutes later some details can be forgotten.
- You can go back to Saved Reports to edit or add to an earlier report if you see the same group again.
- Use the Reference section in the app (this library) if you forget what belongs in a field or need an example.
- If the app has a map or location feature, use it to pin the exact spot — this makes reports much more useful.
- Battery and storage: The app is designed to be light. Close other apps if your phone is slow.

Field Node is built to be practical for real conditions — low signal, basic phones, and users who need to report quickly without complicated menus. The more consistently you use it, the better the picture your leaders can build from many small reports.`,
  },
];
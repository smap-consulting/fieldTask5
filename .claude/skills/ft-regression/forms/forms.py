"""Test form definitions.  make_forms.py writes each to forms/xlsx/<name>.xlsx.

Each form is {"survey": [rows], "choices": [rows], "settings": {...}, "media": [files]}.
A row is a dict of XLSForm columns.  "{ident:<form>}" in any cell is replaced with
the uploaded ident of that form from state.json, so upload forms in the order listed.
Names start with "ftr_" so they are easy to find and never clash with real forms.
"""

FORMS = {
    # 03 submit
    "ftr_submit": {
        "survey": [
            {"type": "text", "name": "name", "label": "Name", "required": "yes"},
            {"type": "integer", "name": "count", "label": "Count", "constraint": ". < 1000"},
            {"type": "select_one colour", "name": "colour", "label": "Colour"},
            {"type": "calculate", "name": "double", "calculation": "${count} * 2"},
        ],
        "choices": [
            {"list_name": "colour", "name": "red", "label": "Red"},
            {"list_name": "colour", "name": "green", "label": "Green"},
            {"list_name": "colour", "name": "blue", "label": "Blue"},
        ],
    },
    # 04 tasks: submitting ftr_task_src creates a task on ftr_task (task group rule)
    "ftr_task": {
        "survey": [
            {"type": "text", "name": "ref", "label": "Reference"},
            {"type": "text", "name": "result", "label": "Result", "required": "yes"},
        ],
    },
    "ftr_task_src": {
        "survey": [
            {"type": "text", "name": "ref", "label": "Reference", "required": "yes"},
            {"type": "calculate", "name": "assignee", "calculation": "'ft1'"},
        ],
    },
    # 05 update existing record: submitting with stage=new creates a task that updates the record
    "ftr_case": {
        "survey": [
            {"type": "text", "name": "case_ref", "label": "Case reference", "required": "yes"},
            {"type": "select_one stage", "name": "stage", "label": "Stage", "required": "yes"},
            {"type": "text", "name": "notes", "label": "Notes"},
            {"type": "calculate", "name": "assignee", "calculation": "'ft1'"},
        ],
        "choices": [
            {"list_name": "stage", "name": "new", "label": "New"},
            {"list_name": "stage", "name": "done", "label": "Done"},
        ],
    },
    # 06 sub-forms
    "ftr_launched": {
        "survey": [
            {"type": "text", "name": "child_name", "label": "Child name"},
            {"type": "text", "name": "parent_key", "label": "Parent key", "readonly": "yes"},
        ],
    },
    "ftr_launcher": {
        "survey": [
            {"type": "text", "name": "parent_name", "label": "Parent name", "required": "yes"},
            {"type": "child_form", "name": "launch", "label": "Launch child",
             "parameters": "form_identifier={ident:ftr_launched} key_question=parent_key initial=child_name:${parent_name}"},
        ],
    },
    # 07 online lookup against submitted ftr_submit data
    "ftr_lookup": {
        "survey": [
            {"type": "text", "name": "key", "label": "Name to look up"},
            {"type": "calculate", "name": "found",
             "calculation": "lookup('linked_{ident:ftr_submit}', 'colour', 'name', ${key})"},
            {"type": "note", "name": "show", "label": "Found colour: ${found}"},
        ],
    },
    # 08 offline pulldata from an attached CSV
    "ftr_pulldata": {
        "survey": [
            {"type": "text", "name": "fruit", "label": "Fruit"},
            {"type": "calculate", "name": "price", "calculation": "pulldata('ftr_fruit', 'price', 'name', ${fruit})"},
            {"type": "note", "name": "show", "label": "Price: ${price}"},
        ],
        "media": ["ftr_fruit.csv"],
    },
    # 09 smap widgets
    "ftr_widgets": {
        "survey": [
            {"type": "chart", "name": "trend", "label": "Trend chart", "calculation": "join(':', '1', '3', '2', '5')"},
            {"type": "geocompound", "name": "line", "label": "Compound line",
             "appearance": "marker:pit:Pit:pit marker:fault:Fault:fault"},
            {"type": "note", "name": "end_note", "label": "Widgets end"},
        ],
    },
    # 10 geopoint from the device GPS
    "ftr_geo": {
        "survey": [
            {"type": "text", "name": "site", "label": "Site", "required": "yes"},
            {"type": "geopoint", "name": "loc", "label": "Location", "required": "yes"},
        ],
    },
    # background geopoint (needs server 26.12.01+; not yet on dev)
    "ftr_bggeo": {
        "survey": [
            {"type": "text", "name": "sample_id", "label": "Sample ID", "required": "yes"},
            {"type": "background-geopoint", "name": "sample_loc", "label": "", "trigger": "${sample_id}"},
        ],
    },
    # 11 server-pushed form settings: set "Hide on device" on this form in the console
    "ftr_hidden": {
        "survey": [
            {"type": "text", "name": "q", "label": "Hidden form question"},
        ],
    },

    # ---- round 2
    # 15/16 linked survey data: pulldata offline and search() choices from ftr_submit records
    "ftr_linked": {
        "survey": [
            {"type": "text", "name": "key", "label": "Name to find"},
            {"type": "calculate", "name": "colour",
             "calculation": "pulldata('linked_{ident:ftr_submit}', 'colour', 'name', ${key})"},
            {"type": "note", "name": "show", "label": "Linked colour: ${colour}"},
            {"type": "select_one lnames", "name": "pick", "label": "Pick the name",
             "appearance": "search('linked_{ident:ftr_submit}', 'matches', 'name', ${key})"},
        ],
        "choices": [
            {"list_name": "lnames", "name": "name", "label": "name"},
        ],
    },
    # 20 a case updated twice: each stage other than closed creates the next update task
    "ftr_case2": {
        "survey": [
            {"type": "text", "name": "case_ref", "label": "Case reference", "required": "yes"},
            {"type": "select_one stage2", "name": "stage", "label": "Stage", "required": "yes"},
            {"type": "text", "name": "log", "label": "Log"},
            {"type": "calculate", "name": "assignee", "calculation": "'ft1'"},
        ],
        "choices": [
            {"list_name": "stage2", "name": "new", "label": "New"},
            {"list_name": "stage2", "name": "open", "label": "Open"},
            {"list_name": "stage2", "name": "closed", "label": "Closed"},
        ],
    },

    # ---- round 3: online lookups (network on, nothing downloaded first)
    # 21-24 lookup() / lookup_choices() against a CSV attached to the form, read on the server
    "ftr_online_csv": {
        "survey": [
            {"type": "text", "name": "item", "label": "Item"},
            {"type": "text", "name": "cat", "label": "Category"},
            {"type": "calculate", "name": "qty", "calculation": "lookup('ftr_stock', 'qty', 'name', ${item})"},
            {"type": "calculate", "name": "big",
             "calculation": "lookup('ftr_stock', 'name', \"#{category} = ${cat} and cast(#{qty} as integer) > 5\")"},
            {"type": "calculate", "name": "total",
             "calculation": "lookup('ftr_stock', 'qty', 'category', ${cat}, 'sum', 'matches')"},
            {"type": "calculate", "name": "n",
             "calculation": "lookup('ftr_stock', 'qty', 'category', ${cat}, 'count', 'matches')"},
            {"type": "note", "name": "show", "label": "CSV qty=${qty} big=${big} total=${total} n=${n}"},
            {"type": "select_one stockpick", "name": "pick", "label": "Stock item",
             "appearance": "lookup_choices('ftr_stock', 'matches', 'category', ${cat})"},
        ],
        "choices": [
            {"list_name": "stockpick", "name": "name", "label": "name"},
        ],
        "media": ["ftr_stock.csv"],
    },
    # 25-27 lookup() / lookup_choices() against ftr_submit data, including records just submitted
    "ftr_online_linked": {
        "survey": [
            {"type": "text", "name": "prefix", "label": "Name prefix"},
            {"type": "text", "name": "key", "label": "Full name"},
            {"type": "calculate", "name": "n",
             "calculation": "lookup('linked_{ident:ftr_submit}', 'count', 'name', ${prefix}, 'count', 'startswith')"},
            {"type": "calculate", "name": "total",
             "calculation": "lookup('linked_{ident:ftr_submit}', 'count', 'name', ${prefix}, 'sum', 'startswith')"},
            {"type": "calculate", "name": "colour",
             "calculation": "lookup('linked_{ident:ftr_submit}', 'colour', \"#{name} = ${key}\")"},
            {"type": "note", "name": "show", "label": "Linked n=${n} total=${total} colour=${colour}"},
            {"type": "select_one lpick", "name": "pick", "label": "Submitted name",
             "appearance": "lookup_choices('linked_{ident:ftr_submit}', 'startswith', 'name', ${prefix})"},
        ],
        "choices": [
            {"list_name": "lpick", "name": "name", "label": "name"},
        ],
    },

    # ---- round 4 (standard flavour only): more FieldTask task features and local data
    # 28-32 source for rule-created tasks on ftr_task; kind picks the rule (filter), ref and place are
    # the task address so each test can find its own task row
    "ftr_tsrc": {
        "survey": [
            {"type": "text", "name": "ref", "label": "Reference", "required": "yes"},
            {"type": "select_one tkind", "name": "kind", "label": "Kind", "required": "yes"},
            {"type": "text", "name": "place", "label": "Place"},
            {"type": "geopoint", "name": "loc", "label": "Location"},
            {"type": "calculate", "name": "assignee", "calculation": "'ft1'"},
        ],
        "choices": [
            {"list_name": "tkind", "name": "main", "label": "Main"},
            {"list_name": "tkind", "name": "repeat", "label": "Repeat"},
            {"list_name": "tkind", "name": "sched", "label": "Scheduled"},
        ],
    },
    # 37 search_local_data: unsent ftr_submit records are included in pulldata('linked_...')
    "ftr_local": {
        "survey": [
            {"type": "text", "name": "key", "label": "Name to find"},
            {"type": "calculate", "name": "colour",
             "calculation": "pulldata('linked_{ident:ftr_submit}', 'colour', 'name', ${key})"},
            {"type": "note", "name": "show", "label": "Local colour: ${colour}"},
        ],
        "settings": {"search_local_data": "yes"},
    },
    # 41 a launched form that gains a hidden calculated question after its launcher was downloaded.
    # ftr_launched2 is uploaded as version 1; the test replaces it with ftr_launched2_v2 on the server
    "ftr_launched2": {
        "survey": [
            {"type": "text", "name": "child_name", "label": "Child name 2"},
            {"type": "text", "name": "parent_key", "label": "Parent key", "readonly": "yes"},
        ],
    },
    "ftr_launched2_v2": {
        "survey": [
            {"type": "text", "name": "child_name", "label": "Child name 2"},
            {"type": "text", "name": "parent_key", "label": "Parent key", "readonly": "yes"},
            {"type": "calculate", "name": "idstring", "calculation": "concat('ID-', ${child_name})"},
        ],
        "settings": {"form_title": "ftr_launched2"},
    },
    # 42 a draft reopens at the question the user was on when it was saved
    "ftr_draftpos": {
        "survey": [
            {"type": "text", "name": "first", "label": "Draft question one"},
            {"type": "text", "name": "second", "label": "Draft question two"},
            {"type": "text", "name": "third", "label": "Draft question three"},
        ],
    },
    "ftr_launcher2": {
        "survey": [
            {"type": "text", "name": "parent_name", "label": "Parent name", "required": "yes"},
            {"type": "child_form", "name": "launch", "label": "Launch child",
             "parameters": "form_identifier={ident:ftr_launched2} key_question=parent_key initial=child_name:${parent_name}"},
        ],
    },
}

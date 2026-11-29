"""Changing organisation in Settings (password login) switches the server and the device's forms."""
from _org import check_switch

CATEGORY = "organisation"


def run(t):
    check_switch(t)

# Minimal stand-in for Locale::Maketext::Simple, which Git for Windows' perl lacks.
# OpenSSL's Configure loads it indirectly (IPC::Cmd -> Params::Check) only for message text.
package Locale::Maketext::Simple;
use strict;
use warnings;

sub import {
    my $caller = caller;
    no strict 'refs';
    *{"${caller}::loc"} = sub {
        my ($fmt, @args) = @_;
        $fmt =~ s/\[_(\d+)\]/defined $args[$1 - 1] ? $args[$1 - 1] : ''/ge;
        $fmt =~ s/%(\d+)/defined $args[$1 - 1] ? $args[$1 - 1] : ''/ge;
        return $fmt;
    };
    *{"${caller}::loc_lang"} = sub { };
}

1;

# Minimal stand-in for ExtUtils::MakeMaker, which Git for Windows' perl lacks.
# IPC::Cmd::can_run (used by OpenSSL's Configure) only needs MM->maybe_command.
package ExtUtils::MakeMaker;
use strict;
use warnings;
our $VERSION = '7.70';

package MM;
sub maybe_command {
    my ($self, $file) = @_;
    for my $candidate ($file, "$file.exe", "$file.cmd", "$file.bat") {
        return $candidate if -f $candidate && -x _;
    }
    return;
}

1;

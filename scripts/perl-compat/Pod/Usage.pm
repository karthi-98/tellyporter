# Minimal stand-in for Pod::Usage, which Git for Windows' perl lacks.
# OpenSSL's configdata.pm imports it only to print --help text.
package Pod::Usage;
use strict;
use warnings;
use Exporter 'import';
our @EXPORT = qw(pod2usage);

sub pod2usage {
    my %args = @_ == 1 ? (-exitval => $_[0]) : @_;
    print STDERR "$args{-message}\n" if defined $args{-message};
    exit(defined $args{-exitval} && $args{-exitval} =~ /^\d+$/ ? $args{-exitval} : 2);
}

1;
